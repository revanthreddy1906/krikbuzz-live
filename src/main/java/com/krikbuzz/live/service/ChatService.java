package com.krikbuzz.live.service;

import com.krikbuzz.live.dto.ApiDtos.ChatMessageView;
import com.krikbuzz.live.dto.ApiDtos.ChatRequest;
import com.krikbuzz.live.exception.ApiException;
import com.krikbuzz.live.model.ChatMessageEntity;
import com.krikbuzz.live.realtime.MatchEventBroadcaster;
import com.krikbuzz.live.repository.ChatMessageRepository;
import com.krikbuzz.live.repository.MatchRepository;
import com.krikbuzz.live.security.AuthUser;
import com.krikbuzz.live.security.RateLimiterService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ChatService {

    private final ChatMessageRepository chatRepository;
    private final MatchRepository matchRepository;
    private final RateLimiterService rateLimiter;
    private final ModerationService moderationService;
    private final MatchEventBroadcaster broadcaster;
    private final ObjectMapper objectMapper;

    public ChatService(
            ChatMessageRepository chatRepository,
            MatchRepository matchRepository,
            RateLimiterService rateLimiter,
            ModerationService moderationService,
            MatchEventBroadcaster broadcaster,
            ObjectMapper objectMapper
    ) {
        this.chatRepository = chatRepository;
        this.matchRepository = matchRepository;
        this.rateLimiter = rateLimiter;
        this.moderationService = moderationService;
        this.broadcaster = broadcaster;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public ChatMessageView postMessage(String matchId, AuthUser user, ChatRequest request) {
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId);
        }
        String text = request.text().trim();
        if (text.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Message text cannot be empty.");
        }

        // 1. Check rate limit: 5 messages per 10 seconds per user
        RateLimiterService.RateLimitResult limit = rateLimiter.checkAndConsume(user.userId());
        if (!limit.allowed()) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Rate limit exceeded: maximum 5 messages per 10 seconds. Please slow down.",
                    limit.retryAfterSeconds()
            );
        }

        // 2. AI + local moderation (HTTP 422 on abusive content)
        ModerationService.ModerationResult mod = moderationService.checkMessage(text);
        if (mod.blocked()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Message blocked by moderation: " + mod.reason());
        }

        // 3. Persist & broadcast
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setMatchId(matchId);
        entity.setUserId(user.userId());
        entity.setUserName(user.name());
        entity.setUserRole(user.role().toApiValue());
        entity.setText(text);
        ChatMessageEntity saved = chatRepository.save(entity);
        ChatMessageView view = toView(saved);

        try {
            Map<String, Object> evt = new LinkedHashMap<>();
            evt.put("type", "chat");
            evt.put("message", view);
            broadcaster.publishEvent(matchId, objectMapper.writeValueAsString(evt));
        } catch (Exception ignored) {
        }
        return view;
    }

    @Transactional(readOnly = true)
    public List<ChatMessageView> getRecentMessages(String matchId) {
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId);
        }
        List<ChatMessageEntity> desc = new ArrayList<>(chatRepository.findTop100ByMatchIdOrderByCreatedAtDesc(matchId));
        Collections.reverse(desc);
        return desc.stream().map(this::toView).toList();
    }

    private ChatMessageView toView(ChatMessageEntity m) {
        return new ChatMessageView(
                m.getId(), m.getMatchId(), m.getUserId(), m.getUserName(),
                m.getUserRole(), m.getText(), m.getCreatedAt()
        );
    }
}
