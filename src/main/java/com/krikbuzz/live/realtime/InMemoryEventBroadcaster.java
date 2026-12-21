package com.krikbuzz.live.realtime;

import com.krikbuzz.live.dto.ApiDtos.BallView;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryEventBroadcaster implements MatchEventBroadcaster {

    private final MatchWebSocketHandler webSocketHandler;
    private final ObjectMapper objectMapper;

    public InMemoryEventBroadcaster(MatchWebSocketHandler webSocketHandler, ObjectMapper objectMapper) {
        this.webSocketHandler = webSocketHandler;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publishBall(BallView ball) {
        String json = objectMapper.writeValueAsString(ball);
        webSocketHandler.broadcastBallLocal(ball.matchId(), ball.seq(), json);
    }

    @Override
    public void publishEvent(String matchId, String eventJson) {
        webSocketHandler.broadcastEventLocal(matchId, eventJson);
    }
}
