package com.krikbuzz.live.controller;

import com.krikbuzz.live.dto.ApiDtos.BallView;
import com.krikbuzz.live.dto.ApiDtos.InningsSummaryView;
import com.krikbuzz.live.dto.ApiDtos.MatchView;
import com.krikbuzz.live.dto.ApiDtos.SimulateRequest;
import com.krikbuzz.live.security.AuthContext;
import com.krikbuzz.live.service.MatchEngineService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/matches")
public class MatchController {

    private final MatchEngineService matchEngineService;

    public MatchController(MatchEngineService matchEngineService) {
        this.matchEngineService = matchEngineService;
    }

    @GetMapping
    public Map<String, List<MatchView>> listMatches() {
        return Map.of("matches", matchEngineService.listMatches());
    }

    @GetMapping("/{id}")
    public MatchView getMatch(@PathVariable String id) {
        return matchEngineService.getMatch(id);
    }

    @GetMapping("/{id}/balls")
    public Map<String, List<BallView>> getBalls(
            @PathVariable String id,
            @RequestParam(name = "since", defaultValue = "0") long since
    ) {
        long safeSince = Math.max(0L, since);
        return Map.of("balls", matchEngineService.getBallsSince(id, safeSince));
    }

    @GetMapping("/{id}/summary")
    public Map<String, List<InningsSummaryView>> getSummaries(@PathVariable String id) {
        return Map.of("summaries", matchEngineService.getSummaries(id));
    }

    @PostMapping("/{id}/simulate")
    public BallView simulate(
            @PathVariable String id,
            @RequestBody(required = false) SimulateRequest request,
            HttpServletRequest httpRequest
    ) {
        // Strictly enforced server-side: 401 if unauthenticated, 403 if FAN role.
        AuthContext.requireAdmin(httpRequest);
        return matchEngineService.simulateNextBall(id, request);
    }
}
