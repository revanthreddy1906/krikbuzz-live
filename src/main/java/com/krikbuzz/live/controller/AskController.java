package com.krikbuzz.live.controller;

import com.krikbuzz.live.dto.ApiDtos.AskRequest;
import com.krikbuzz.live.dto.ApiDtos.AskResponse;
import com.krikbuzz.live.dto.ApiDtos.ScoreboardSnapshot;
import com.krikbuzz.live.exception.ApiException;
import com.krikbuzz.live.model.BallEntity;
import com.krikbuzz.live.model.MatchEntity;
import com.krikbuzz.live.repository.BallRepository;
import com.krikbuzz.live.repository.MatchRepository;
import com.krikbuzz.live.service.AiService;
import com.krikbuzz.live.service.MatchStatsService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/matches/{id}/ask")
public class AskController {

    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final MatchStatsService statsService;
    private final AiService aiService;

    public AskController(
            MatchRepository matchRepository,
            BallRepository ballRepository,
            MatchStatsService statsService,
            AiService aiService
    ) {
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.statsService = statsService;
        this.aiService = aiService;
    }

    @PostMapping
    public AskResponse ask(
            @PathVariable String id,
            @Valid @RequestBody AskRequest request
    ) {
        MatchEntity match = matchRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + id));
        List<BallEntity> roundBalls = ballRepository
                .findByMatchIdAndRoundNumberOrderBySeqAsc(id, match.getCurrentRound());
        ScoreboardSnapshot snapshot = statsService.computeSnapshot(match, roundBalls);
        return aiService.askMatch(match, snapshot, roundBalls, request.question());
    }
}
