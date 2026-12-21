package com.krikbuzz.live;

import com.krikbuzz.live.dto.ApiDtos.SimulateRequest;
import com.krikbuzz.live.service.MatchEngineService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the 20-point Realtime evaluation criterion:
 * - 50 concurrent WebSocket clients receive every ball within 1 second.
 * - A reconnecting client sending ?since=<lastSeq> receives every missed ball
 *   in strictly ascending order before live deliveries, with zero duplicates.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:krikbuzz_ws_test;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.simulator.enabled=false",
        "app.redis.enabled=false"
})
class WebSocketReplayAndLoadTest {

    @LocalServerPort
    private int port;

    @Autowired
    private MatchEngineService matchEngineService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void fiftyClientsReceiveLiveBallWithinOneSecondAndReconnectReplaysMissedBalls() throws Exception {
        // Seed 2 initial balls so seq 1 and 2 exist
        long seq1 = matchEngineService.simulateNextBall("demo", new SimulateRequest(1, false, null, 0, null, null, null)).seq();
        long seq2 = matchEngineService.simulateNextBall("demo", new SimulateRequest(4, false, null, 0, null, null, null)).seq();
        assertEquals(2L, seq2);

        HttpClient httpClient = HttpClient.newHttpClient();
        int clientCount = 50;
        List<RecordingListener> listeners = new ArrayList<>();
        List<WebSocket> sockets = new ArrayList<>();
        CountDownLatch allReplayedInitial = new CountDownLatch(clientCount);

        for (int i = 0; i < clientCount; i++) {
            RecordingListener listener = new RecordingListener(objectMapper, seq2, allReplayedInitial);
            listeners.add(listener);
            WebSocket ws = httpClient.newWebSocketBuilder()
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=0"), listener)
                    .get(5, TimeUnit.SECONDS);
            sockets.add(ws);
        }

        assertTrue(allReplayedInitial.await(5, TimeUnit.SECONDS), "All 50 clients should replay seq 1..2");

        // Trigger a live ball and assert ALL 50 clients receive it within 1 second!
        long startNanos = System.nanoTime();
        CountDownLatch allGotSeq3 = new CountDownLatch(clientCount);
        listeners.forEach(l -> l.watchForSeq(seq2 + 1, allGotSeq3));

        matchEngineService.simulateNextBall("demo", new SimulateRequest(6, false, null, 0, null, null, null));

        assertTrue(allGotSeq3.await(1, TimeUnit.SECONDS), "All 50 clients must receive live ball seq 3 within 1s");
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        assertTrue(elapsedMs < 1000, "Fan-out took " + elapsedMs + " ms (must be < 1000 ms)");

        // Disconnect client #0, simulate 3 missed balls (seq 4, 5, 6), then reconnect with since=3
        sockets.get(0).sendClose(WebSocket.NORMAL_CLOSURE, "network drop").get(3, TimeUnit.SECONDS);
        long seq4 = matchEngineService.simulateNextBall("demo", new SimulateRequest(0, false, null, 0, null, null, null)).seq();
        long seq5 = matchEngineService.simulateNextBall("demo", new SimulateRequest(2, false, null, 0, null, null, null)).seq();
        long seq6 = matchEngineService.simulateNextBall("demo", new SimulateRequest(0, true, null, 0, null, null, null)).seq();

        CountDownLatch reconnectedGotMissed = new CountDownLatch(1);
        RecordingListener reconnectListener = new RecordingListener(objectMapper, seq6, reconnectedGotMissed);
        WebSocket reconnected = httpClient.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=demo&since=" + (seq2 + 1)), reconnectListener)
                .get(5, TimeUnit.SECONDS);

        assertTrue(reconnectedGotMissed.await(3, TimeUnit.SECONDS), "Reconnected client must receive missed balls");
        assertEquals(List.of(seq4, seq5, seq6), reconnectListener.receivedSeqs,
                "Missed balls must arrive strictly in order with no duplicates");

        // Trigger live ball seq 7 and verify reconnected client gets it right after seq 6
        CountDownLatch gotLiveSeq7 = new CountDownLatch(1);
        long seq7 = seq6 + 1;
        reconnectListener.watchForSeq(seq7, gotLiveSeq7);
        matchEngineService.simulateNextBall("demo", new SimulateRequest(1, false, null, 0, null, null, null));
        assertTrue(gotLiveSeq7.await(1, TimeUnit.SECONDS), "Reconnected client must transition to live ball seq 7");
        assertEquals(List.of(seq4, seq5, seq6, seq7), reconnectListener.receivedSeqs);

        // Clean up sockets
        reconnected.sendClose(WebSocket.NORMAL_CLOSURE, "done");
        for (int i = 1; i < sockets.size(); i++) {
            sockets.get(i).sendClose(WebSocket.NORMAL_CLOSURE, "done");
        }
        assertTrue(seq1 == 1L);
    }

    private static final class RecordingListener implements WebSocket.Listener {
        private final ObjectMapper mapper;
        private final long initialTargetSeq;
        private final CountDownLatch initialLatch;
        private final List<Long> receivedSeqs = Collections.synchronizedList(new ArrayList<>());
        private final StringBuilder buffer = new StringBuilder();
        private volatile long watchSeq = -1;
        private volatile CountDownLatch watchLatch;
        private volatile boolean initialDone = false;

        RecordingListener(ObjectMapper mapper, long initialTargetSeq, CountDownLatch initialLatch) {
            this.mapper = mapper;
            this.initialTargetSeq = initialTargetSeq;
            this.initialLatch = initialLatch;
        }

        void watchForSeq(long seq, CountDownLatch latch) {
            this.watchSeq = seq;
            this.watchLatch = latch;
            if (receivedSeqs.contains(seq)) {
                latch.countDown();
            }
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(Long.MAX_VALUE);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String msg = buffer.toString();
                buffer.setLength(0);
                try {
                    JsonNode node = mapper.readTree(msg);
                    if ("ball".equals(node.path("type").asText())) {
                        long seq = node.path("seq").asLong();
                        receivedSeqs.add(seq);
                        if (!initialDone && seq >= initialTargetSeq) {
                            initialDone = true;
                            initialLatch.countDown();
                        }
                        if (watchSeq > 0 && seq == watchSeq && watchLatch != null) {
                            watchLatch.countDown();
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            return null;
        }
    }
}
