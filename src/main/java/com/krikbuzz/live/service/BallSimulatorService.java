package com.krikbuzz.live.service;

import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.model.MatchEntity;
import com.krikbuzz.live.repository.MatchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Drives the always-live `demo` match (at least one ball every 3 seconds, looping forever).
 */
@Service
public class BallSimulatorService {

    private static final Logger log = LoggerFactory.getLogger(BallSimulatorService.class);

    private final MatchRepository matchRepository;
    private final MatchEngineService matchEngineService;
    private final AppProperties properties;

    public BallSimulatorService(
            MatchRepository matchRepository,
            MatchEngineService matchEngineService,
            AppProperties properties
    ) {
        this.matchRepository = matchRepository;
        this.matchEngineService = matchEngineService;
        this.properties = properties;
    }

    private volatile List<String> cachedAutoSimIds = List.of();
    private volatile long lastRefreshMs = 0L;

    @Scheduled(fixedDelayString = "${app.simulator.interval-ms:2800}", initialDelay = 3000)
    public void tick() {
        if (!properties.getSimulator().isEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (cachedAutoSimIds.isEmpty() || now - lastRefreshMs > 30_000L) {
            cachedAutoSimIds = matchRepository.findAll().stream()
                    .filter(MatchEntity::isAutoSimulate)
                    .map(MatchEntity::getId)
                    .toList();
            lastRefreshMs = now;
        }
        for (String matchId : cachedAutoSimIds) {
            try {
                matchEngineService.simulateNextBall(matchId, null);
            } catch (Exception e) {
                log.warn("Simulator tick failed for match {}: {}", matchId, e.getMessage());
                lastRefreshMs = 0L;
            }
        }
    }

    public void forceRefreshTargets() {
        lastRefreshMs = 0L;
    }
}
