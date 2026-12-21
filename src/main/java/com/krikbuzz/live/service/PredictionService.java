package com.krikbuzz.live.service;

import com.krikbuzz.live.dto.ApiDtos.LeaderboardEntry;
import com.krikbuzz.live.dto.ApiDtos.PredictionRequest;
import com.krikbuzz.live.dto.ApiDtos.PredictionView;
import com.krikbuzz.live.exception.ApiException;
import com.krikbuzz.live.model.BallEntity;
import com.krikbuzz.live.model.MatchEntity;
import com.krikbuzz.live.model.PredictionEntity;
import com.krikbuzz.live.realtime.MatchEventBroadcaster;
import com.krikbuzz.live.repository.BallRepository;
import com.krikbuzz.live.repository.MatchRepository;
import com.krikbuzz.live.repository.PredictionRepository;
import com.krikbuzz.live.security.AuthUser;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

@Service
public class PredictionService {

    private final PredictionRepository predictionRepository;
    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final MatchEventBroadcaster broadcaster;
    private final ObjectMapper objectMapper;

    public PredictionService(
            PredictionRepository predictionRepository,
            MatchRepository matchRepository,
            BallRepository ballRepository,
            MatchEventBroadcaster broadcaster,
            ObjectMapper objectMapper
    ) {
        this.predictionRepository = predictionRepository;
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.broadcaster = broadcaster;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public PredictionView createPrediction(String matchId, AuthUser user, PredictionRequest request) {
        String bucket = request.bucket().trim();
        if (!MatchStatsService.isValidBucket(bucket)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Bucket must be one of: 0-5, 6-10, 11+.");
        }

        MatchEntity match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));

        if (request.innings() < 1 || request.innings() > 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Innings must be 1 or 2.");
        }
        if (request.over() < 1 || request.over() > match.getOversPerInnings()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Over must be between 1 and " + match.getOversPerInnings() + ".");
        }

        // Locking rule: cannot predict an innings that already finished, or an over that has already started.
        if (request.innings() < match.getCurrentInnings()) {
            throw new ApiException(HttpStatus.CONFLICT, "Innings " + request.innings() + " has already finished.");
        }
        if (request.innings() == match.getCurrentInnings()) {
            long legalBalls = ballRepository.countByMatchIdAndRoundNumberAndInningsAndLegalTrue(
                    matchId, match.getCurrentRound(), match.getCurrentInnings());
            // Over k starts as soon as legal ball (k-1)*6 + 1 is bowled.
            int startedOvers = (int) ((legalBalls + 5) / 6);
            if (request.over() <= startedOvers) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Predictions are locked for over " + request.over() + " because it has already started.");
            }
        }

        // Check one prediction per fan per over
        Optional<PredictionEntity> existing = predictionRepository
                .findByMatchIdAndRoundNumberAndUserIdAndInningsAndOverNumber(
                        matchId, match.getCurrentRound(), user.userId(), request.innings(), request.over());
        if (existing.isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "You already submitted a prediction for innings " + request.innings() + " over " + request.over() + ".");
        }

        PredictionEntity entity = new PredictionEntity();
        entity.setMatchId(matchId);
        entity.setRoundNumber(match.getCurrentRound());
        entity.setUserId(user.userId());
        entity.setUserName(user.name());
        entity.setInnings(request.innings());
        entity.setOverNumber(request.over());
        entity.setBucket(bucket);

        try {
            PredictionEntity saved = predictionRepository.saveAndFlush(entity);
            return toView(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "Duplicate prediction for this over is not allowed.");
        }
    }

    /**
     * Scores all unscored predictions for a completed over:
     * 10 points for exact bucket, 3 points for adjacent bucket, 0 otherwise.
     */
    @Transactional
    public int scoreCompletedOver(String matchId, int roundNumber, int innings, int overNumber) {
        List<PredictionEntity> pending = predictionRepository
                .findByMatchIdAndRoundNumberAndInningsAndOverNumberAndScoredFalse(
                        matchId, roundNumber, innings, overNumber);
        if (pending.isEmpty()) {
            return 0;
        }
        List<BallEntity> overBalls = ballRepository
                .findByMatchIdAndRoundNumberAndInningsAndOverNumberOrderBySeqAsc(
                        matchId, roundNumber, innings, overNumber);
        int actualRuns = 0;
        for (BallEntity b : overBalls) {
            actualRuns += b.getTotalRuns();
        }
        String actualBucket = MatchStatsService.bucketForRuns(actualRuns);
        int actualIdx = MatchStatsService.bucketIndex(actualBucket);

        for (PredictionEntity p : pending) {
            int predIdx = MatchStatsService.bucketIndex(p.getBucket());
            int diff = Math.abs(predIdx - actualIdx);
            int pts = diff == 0 ? 10 : (diff == 1 ? 3 : 0);
            p.setActualRuns(actualRuns);
            p.setActualBucket(actualBucket);
            p.setPoints(pts);
            p.setScored(true);
        }
        predictionRepository.saveAll(pending);

        // Broadcast updated leaderboard live
        try {
            List<LeaderboardEntry> board = getLeaderboard(matchId);
            Map<String, Object> evt = new LinkedHashMap<>();
            evt.put("type", "leaderboard");
            evt.put("matchId", matchId);
            evt.put("innings", innings);
            evt.put("over", overNumber);
            evt.put("actualRuns", actualRuns);
            evt.put("actualBucket", actualBucket);
            evt.put("leaderboard", board);
            broadcaster.publishEvent(matchId, objectMapper.writeValueAsString(evt));
        } catch (Exception ignored) {
        }
        return pending.size();
    }

    @Transactional(readOnly = true)
    public List<LeaderboardEntry> getLeaderboard(String matchId) {
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId);
        }
        List<PredictionEntity> all = predictionRepository.findByMatchIdOrderByCreatedAtDesc(matchId);
        Map<Long, MutableRow> rows = new LinkedHashMap<>();
        for (PredictionEntity p : all) {
            MutableRow r = rows.computeIfAbsent(p.getUserId(), id -> new MutableRow(id, p.getUserName()));
            r.name = p.getUserName();
            r.totalPredictions++;
            if (p.isScored()) {
                r.points += p.getPoints();
                if (p.getPoints() == 10) r.exactHits++;
                else if (p.getPoints() == 3) r.closeHits++;
            }
        }
        List<MutableRow> sorted = new ArrayList<>(rows.values());
        sorted.sort(Comparator
                .comparingInt((MutableRow r) -> r.points).reversed()
                .thenComparingInt((MutableRow r) -> r.exactHits).reversed()
                .thenComparingInt((MutableRow r) -> r.closeHits).reversed()
                .thenComparing(r -> r.name.toLowerCase()));

        List<LeaderboardEntry> out = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            MutableRow r = sorted.get(i);
            out.add(new LeaderboardEntry(i + 1, r.userId, r.name, r.points, r.exactHits, r.closeHits, r.totalPredictions));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<PredictionView> getUserPredictions(String matchId, Long userId) {
        MatchEntity match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));
        return predictionRepository
                .findByMatchIdAndRoundNumberAndUserIdOrderByInningsAscOverNumberAsc(
                        matchId, match.getCurrentRound(), userId)
                .stream()
                .map(this::toView)
                .toList();
    }

    public PredictionView toView(PredictionEntity p) {
        return new PredictionView(
                p.getId(), p.getMatchId(), p.getRoundNumber(), p.getUserId(), p.getUserName(),
                p.getInnings(), p.getOverNumber(), p.getBucket(),
                p.isScored(), p.getActualRuns(), p.getActualBucket(), p.getPoints(), p.getCreatedAt()
        );
    }

    private static final class MutableRow {
        final Long userId;
        String name;
        int points;
        int exactHits;
        int closeHits;
        int totalPredictions;

        MutableRow(Long userId, String name) {
            this.userId = userId;
            this.name = name;
        }
    }
}
