package com.krikbuzz.live.controller;

import com.krikbuzz.live.dto.ApiDtos.LeaderboardEntry;
import com.krikbuzz.live.dto.ApiDtos.PredictionRequest;
import com.krikbuzz.live.dto.ApiDtos.PredictionView;
import com.krikbuzz.live.security.AuthContext;
import com.krikbuzz.live.security.AuthUser;
import com.krikbuzz.live.service.PredictionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/matches/{id}")
public class PredictionController {

    private final PredictionService predictionService;

    public PredictionController(PredictionService predictionService) {
        this.predictionService = predictionService;
    }

    @PostMapping("/predictions")
    public ResponseEntity<PredictionView> predict(
            @PathVariable String id,
            @Valid @RequestBody PredictionRequest request,
            HttpServletRequest httpRequest
    ) {
        AuthUser user = AuthContext.requireUser(httpRequest);
        PredictionView created = predictionService.createPrediction(id, user, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/predictions/me")
    public Map<String, List<PredictionView>> myPredictions(
            @PathVariable String id,
            HttpServletRequest httpRequest
    ) {
        AuthUser user = AuthContext.requireUser(httpRequest);
        return Map.of("predictions", predictionService.getUserPredictions(id, user.userId()));
    }

    @GetMapping("/leaderboard")
    public Map<String, List<LeaderboardEntry>> leaderboard(@PathVariable String id) {
        return Map.of("leaderboard", predictionService.getLeaderboard(id));
    }
}
