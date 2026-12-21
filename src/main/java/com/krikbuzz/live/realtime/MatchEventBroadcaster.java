package com.krikbuzz.live.realtime;

import com.krikbuzz.live.dto.ApiDtos.BallView;

public interface MatchEventBroadcaster {
    void publishBall(BallView ball);
    void publishEvent(String matchId, String eventJson);
}
