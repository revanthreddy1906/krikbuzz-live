package com.krikbuzz.live.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.ObjectMapper;

import com.krikbuzz.live.dto.ApiDtos.BallView;
import com.krikbuzz.live.model.BallEntity;
import com.krikbuzz.live.model.MatchEntity;
import com.krikbuzz.live.repository.BallRepository;
import com.krikbuzz.live.repository.MatchRepository;
import com.krikbuzz.live.service.MatchStatsService;

import java.io.IOException;
import java.net.URI;
import java.util.*;
import java.util.concurrent.*;

/**
 * Native WebSocket hub at /ws?matchId=<id>&since=<seq>.
 *
 * Guarantees gap-free, strictly ordered replay-before-live:
 * 1. Register client session in SYNCING state with a bounded pending queue.
 * 2. Read all persisted balls with seq > since ordered ASC.
 * 3. Send missed balls in order, tracking lastSentSeq.
 * 4. Drain any live balls queued while replaying (skipping seq <= lastSentSeq).
 * 5. Atomically switch session to LIVE state.
 */
@Component
public class MatchWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(MatchWebSocketHandler.class);

    private final BallRepository ballRepository;
    private final MatchRepository matchRepository;
    private final MatchStatsService matchStatsService;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<String, CopyOnWriteArraySet<ClientState>> rooms = new ConcurrentHashMap<>();
    private final ExecutorService replayExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public MatchWebSocketHandler(
            BallRepository ballRepository,
            MatchRepository matchRepository,
            MatchStatsService matchStatsService,
            ObjectMapper objectMapper
    ) {
        this.ballRepository = ballRepository;
        this.matchRepository = matchRepository;
        this.matchStatsService = matchStatsService;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Map<String, String> query = parseQuery(session.getUri());
        String matchId = query.getOrDefault("matchId", "demo").trim();
        if (matchId.isEmpty()) matchId = "demo";
        long since = parseLong(query.get("since"), 0L);

        ClientState client = new ClientState(session, matchId, since);
        rooms.computeIfAbsent(matchId, k -> new CopyOnWriteArraySet<>()).add(client);

        final String targetMatchId = matchId;
        replayExecutor.submit(() -> performReplayThenActivate(client, targetMatchId, since));
    }

    private void performReplayThenActivate(ClientState client, String matchId, long since) {
        try {
            Optional<MatchEntity> matchOpt = matchRepository.findById(matchId);
            long effectiveSince = since;
            if (since == 0 && matchOpt.isPresent() && matchOpt.get().getLastSeq() > 300) {
                effectiveSince = matchOpt.get().getLastSeq() - 300;
            }
            List<BallEntity> missed = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, effectiveSince);
            if (!missed.isEmpty()) {
                var snapshot = matchOpt
                        .map(m -> matchStatsService.computeSnapshot(
                                m, ballRepository.findByMatchIdAndRoundNumberOrderBySeqAsc(matchId, m.getCurrentRound())))
                        .orElse(null);

                for (int i = 0; i < missed.size(); i++) {
                    if (!client.session.isOpen()) return;
                    BallEntity b = missed.get(i);
                    // Attach full scoreboard only to the final replayed ball to keep frames tiny & fast
                    var attach = (i == missed.size() - 1) ? snapshot : null;
                    BallView view = matchStatsService.toBallView(b, attach);
                    String json = objectMapper.writeValueAsString(view);
                    client.sendBallIfNewer(b.getSeq(), json);
                }
            }
            // Drain buffered live balls and transition atomically to LIVE
            client.drainAndGoLive();
        } catch (Exception e) {
            log.warn("WebSocket replay failed for match={} session={}: {}", matchId, client.session.getId(), e.getMessage());
            removeClient(client);
            try {
                if (client.session.isOpen()) {
                    client.session.close(CloseStatus.SERVER_ERROR);
                }
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String payload = message.getPayload();
        if (payload == null || payload.isBlank()) return;
        try {
            if (payload.contains("\"ping\"")) {
                synchronized (session) {
                    if (session.isOpen()) {
                        session.sendMessage(new TextMessage("{\"type\":\"pong\"}"));
                    }
                }
            }
        } catch (IOException ignored) {
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        removeBySessionId(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        removeBySessionId(session.getId());
    }

    public void broadcastBallLocal(String matchId, long seq, String jsonPayload) {
        CopyOnWriteArraySet<ClientState> set = rooms.get(matchId);
        if (set == null || set.isEmpty()) return;

        List<ClientState> dead = null;
        for (ClientState client : set) {
            if (!client.session.isOpen()) {
                if (dead == null) dead = new ArrayList<>();
                dead.add(client);
                continue;
            }
            if (!client.enqueueOrSendBall(seq, jsonPayload)) {
                if (dead == null) dead = new ArrayList<>();
                dead.add(client);
            }
        }
        if (dead != null) {
            for (ClientState d : dead) {
                set.remove(d);
            }
        }
    }

    public void broadcastEventLocal(String matchId, String jsonPayload) {
        CopyOnWriteArraySet<ClientState> set = rooms.get(matchId);
        if (set == null || set.isEmpty()) return;

        List<ClientState> dead = null;
        for (ClientState client : set) {
            if (!client.session.isOpen() || !client.sendRaw(jsonPayload)) {
                if (dead == null) dead = new ArrayList<>();
                dead.add(client);
            }
        }
        if (dead != null) {
            for (ClientState d : dead) {
                set.remove(d);
            }
        }
    }

    public int getConnectedClientCount(String matchId) {
        CopyOnWriteArraySet<ClientState> set = rooms.get(matchId);
        return set == null ? 0 : set.size();
    }

    private void removeClient(ClientState client) {
        CopyOnWriteArraySet<ClientState> set = rooms.get(client.matchId);
        if (set != null) {
            set.remove(client);
        }
    }

    private void removeBySessionId(String sessionId) {
        for (CopyOnWriteArraySet<ClientState> set : rooms.values()) {
            set.removeIf(c -> c.session.getId().equals(sessionId));
        }
    }

    private Map<String, String> parseQuery(URI uri) {
        if (uri == null || uri.getRawQuery() == null) return Map.of();
        Map<String, String> out = new HashMap<>();
        var params = UriComponentsBuilder.fromUri(uri).build().getQueryParams();
        params.forEach((k, v) -> {
            if (v != null && !v.isEmpty()) out.put(k, v.get(0));
        });
        return out;
    }

    private long parseLong(String value, long fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Math.max(0L, Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static final class ClientState {
        final WebSocketSession session;
        final String matchId;
        private final Object lock = new Object();
        private final Deque<PendingBall> pending = new ArrayDeque<>();
        private boolean live = false;
        private long lastSentSeq;

        ClientState(WebSocketSession session, String matchId, long since) {
            this.session = session;
            this.matchId = matchId;
            this.lastSentSeq = since;
        }

        boolean sendBallIfNewer(long seq, String json) {
            synchronized (lock) {
                if (seq <= lastSentSeq) return true;
                if (!writeMessage(json)) return false;
                lastSentSeq = seq;
                return true;
            }
        }

        boolean enqueueOrSendBall(long seq, String json) {
            synchronized (lock) {
                if (!live) {
                    if (pending.size() < 500) {
                        pending.addLast(new PendingBall(seq, json));
                    }
                    return true;
                }
                if (seq <= lastSentSeq) return true;
                if (!writeMessage(json)) return false;
                lastSentSeq = seq;
                return true;
            }
        }

        void drainAndGoLive() {
            synchronized (lock) {
                while (!pending.isEmpty()) {
                    PendingBall next = pending.pollFirst();
                    if (next.seq > lastSentSeq) {
                        if (!writeMessage(next.json)) {
                            return;
                        }
                        lastSentSeq = next.seq;
                    }
                }
                live = true;
            }
        }

        boolean sendRaw(String json) {
            synchronized (lock) {
                return writeMessage(json);
            }
        }

        private boolean writeMessage(String json) {
            if (!session.isOpen()) return false;
            try {
                session.sendMessage(new TextMessage(json));
                return true;
            } catch (IOException | IllegalStateException e) {
                return false;
            }
        }
    }

    private record PendingBall(long seq, String json) {
    }
}
