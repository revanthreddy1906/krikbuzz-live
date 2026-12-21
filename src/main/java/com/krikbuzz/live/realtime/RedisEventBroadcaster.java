package com.krikbuzz.live.realtime;

import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.dto.ApiDtos.BallView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * G1: Redis Pub/Sub broadcaster allowing multiple WebSocket hub instances to fan out every
 * ball, commentary update, chat message, and leaderboard update consistently.
 */
@Component
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "true")
public class RedisEventBroadcaster implements MatchEventBroadcaster, MessageListener {

    private static final Logger log = LoggerFactory.getLogger(RedisEventBroadcaster.class);

    private final StringRedisTemplate redisTemplate;
    private final MatchWebSocketHandler webSocketHandler;
    private final ObjectMapper objectMapper;
    private final String channel;

    public RedisEventBroadcaster(
            StringRedisTemplate redisTemplate,
            MatchWebSocketHandler webSocketHandler,
            ObjectMapper objectMapper,
            AppProperties properties
    ) {
        this.redisTemplate = redisTemplate;
        this.webSocketHandler = webSocketHandler;
        this.objectMapper = objectMapper;
        this.channel = properties.getRedis().getChannel();
    }

    @Override
    public void publishBall(BallView ball) {
        String payload = objectMapper.writeValueAsString(ball);
        publishEnvelope("ball", ball.matchId(), ball.seq(), payload);
    }

    @Override
    public void publishEvent(String matchId, String eventJson) {
        publishEnvelope("event", matchId, 0L, eventJson);
    }

    private void publishEnvelope(String kind, String matchId, long seq, String payload) {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("kind", kind);
        env.put("matchId", matchId);
        env.put("seq", seq);
        env.put("payload", payload);
        redisTemplate.convertAndSend(channel, objectMapper.writeValueAsString(env));
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String raw = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode env = objectMapper.readTree(raw);
            String kind = env.path("kind").asText();
            String matchId = env.path("matchId").asText();
            long seq = env.path("seq").asLong(0);
            String payload = env.path("payload").asText();
            if ("ball".equals(kind)) {
                webSocketHandler.broadcastBallLocal(matchId, seq, payload);
            } else {
                webSocketHandler.broadcastEventLocal(matchId, payload);
            }
        } catch (Exception e) {
            log.warn("Failed to process Redis pub/sub message: {}", e.getMessage());
        }
    }
}
