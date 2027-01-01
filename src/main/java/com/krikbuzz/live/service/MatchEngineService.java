package com.krikbuzz.live.service;

import com.krikbuzz.live.dto.ApiDtos.*;
import com.krikbuzz.live.exception.ApiException;
import com.krikbuzz.live.model.BallEntity;
import com.krikbuzz.live.model.InningsSummaryEntity;
import com.krikbuzz.live.model.MatchEntity;
import com.krikbuzz.live.realtime.MatchEventBroadcaster;
import com.krikbuzz.live.repository.BallRepository;
import com.krikbuzz.live.repository.InningsSummaryRepository;
import com.krikbuzz.live.repository.MatchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Core match engine: persists each delivery with a strictly increasing seq,
 * calculates exact score/overs/run-rate, scores completed overs for predictions,
 * handles innings transitions and seamless looping for the always-live demo match,
 * broadcasts balls immediately (<50ms), and enriches commentary asynchronously.
 */
@Service
public class MatchEngineService {

    private static final Logger log = LoggerFactory.getLogger(MatchEngineService.class);

    public static final List<String> TEAM_A_LINEUP = List.of(
            "R. Sharma", "Y. Jaiswal", "V. Kohli", "S. Yadav", "R. Pant",
            "H. Pandya", "R. Jadeja", "A. Patel", "J. Bumrah", "A. Singh", "K. Yadav"
    );

    public static final List<String> TEAM_B_LINEUP = List.of(
            "T. Head", "M. Marsh", "S. Smith", "G. Maxwell", "M. Stoinis",
            "T. David", "M. Wade", "P. Cummins", "M. Starc", "A. Zampa", "J. Hazlewood"
    );

    public static final List<String> TEAM_A_BOWLERS = List.of(
            "J. Bumrah", "A. Singh", "H. Pandya", "K. Yadav", "R. Jadeja"
    );

    public static final List<String> TEAM_B_BOWLERS = List.of(
            "M. Starc", "J. Hazlewood", "P. Cummins", "A. Zampa", "G. Maxwell"
    );

    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final InningsSummaryRepository summaryRepository;
    private final MatchStatsService statsService;
    private final PredictionService predictionService;
    private final AiService aiService;
    private final MatchEventBroadcaster broadcaster;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    private final ConcurrentHashMap<String, Object> matchLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, MatchView> matchViewCache = new ConcurrentHashMap<>();
    private final ExecutorService aiExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final Random random = new Random();

    public MatchEngineService(
            MatchRepository matchRepository,
            BallRepository ballRepository,
            InningsSummaryRepository summaryRepository,
            MatchStatsService statsService,
            PredictionService predictionService,
            AiService aiService,
            MatchEventBroadcaster broadcaster,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate
    ) {
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.summaryRepository = summaryRepository;
        this.statsService = statsService;
        this.predictionService = predictionService;
        this.aiService = aiService;
        this.broadcaster = broadcaster;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
    }

    public BallView simulateNextBall(String matchId, SimulateRequest request) {
        Object lock = matchLocks.computeIfAbsent(matchId, k -> new Object());
        synchronized (lock) {
            return transactionTemplate.execute(status -> {
                if (request != null && request.toggleAutoSimulate() != null) {
                    toggleAutoSimulate(matchId, request.toggleAutoSimulate());
                }
                return recordDeliveryInternal(matchId, request);
            });
        }
    }

    @Transactional
    protected void toggleAutoSimulate(String matchId, boolean enabled) {
        MatchEntity match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));
        match.setAutoSimulate(enabled);
        match.setUpdatedAt(Instant.now());
        matchRepository.save(match);
    }

    @Transactional
    protected BallView recordDeliveryInternal(String matchId, SimulateRequest request) {
        MatchEntity match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));

        // If previous round finished, seamlessly start a new round while keeping `seq` strictly increasing!
        if ("COMPLETED".equals(match.getStatus())) {
            int nextRound = match.getCurrentRound() + 1;
            match.setCurrentRound(nextRound);
            match.setCurrentInnings(1);
            match.setStatus("LIVE");
            match.setResultNote(null);
            match.setUpdatedAt(Instant.now());
            matchRepository.save(match);
            // Bound DB/RAM usage on infinite-looping demo matches (keep current + previous round only)
            if (nextRound > 2) {
                ballRepository.deleteOldRounds(matchId, nextRound - 1);
            }
        }

        List<BallEntity> roundBalls = ballRepository
                .findByMatchIdAndRoundNumberOrderBySeqAsc(matchId, match.getCurrentRound());

        int currentInnings = match.getCurrentInnings();
        List<BallEntity> innBalls = new ArrayList<>();
        int inn1Runs = 0;
        for (BallEntity b : roundBalls) {
            if (b.getInnings() == 1) inn1Runs += b.getTotalRuns();
            if (b.getInnings() == currentInnings) innBalls.add(b);
        }

        // Current innings state
        List<String> battingOrder = currentInnings == 1 ? TEAM_A_LINEUP : TEAM_B_LINEUP;
        List<String> bowlingPool = currentInnings == 1 ? TEAM_B_BOWLERS : TEAM_A_BOWLERS;

        int legalBallsBefore = 0;
        int runsBefore = 0;
        int wicketsBefore = 0;
        String striker = battingOrder.get(0);
        String nonStriker = battingOrder.get(1);
        Set<String> outPlayers = new HashSet<>();

        for (BallEntity b : innBalls) {
            if (b.isLegal()) legalBallsBefore++;
            runsBefore += b.getTotalRuns();
            if (b.isWicket()) {
                wicketsBefore++;
                outPlayers.add(b.getDismissedBatter() != null ? b.getDismissedBatter() : b.getBatter());
            }
        }

        if (!innBalls.isEmpty()) {
            BallEntity prev = innBalls.get(innBalls.size() - 1);
            striker = prev.getBatter();
            nonStriker = prev.getNonStriker();

            // Replace dismissed batter
            if (prev.isWicket()) {
                String nextBatter = findNextBatter(battingOrder, outPlayers, striker, nonStriker);
                String dismissed = prev.getDismissedBatter() != null ? prev.getDismissedBatter() : striker;
                if (dismissed.equals(striker)) striker = nextBatter;
                else nonStriker = nextBatter;
            }
            // Rotate strike for odd runs off the bat (or byes/leg-byes)
            int crossingRuns = "WIDE".equals(prev.getExtraType()) ? 0 : prev.getRunsOffBat();
            if ("BYE".equals(prev.getExtraType()) || "LEG_BYE".equals(prev.getExtraType())) {
                crossingRuns = prev.getExtraRuns();
            }
            if (crossingRuns % 2 == 1) {
                String tmp = striker;
                striker = nonStriker;
                nonStriker = tmp;
            }
            // End-of-over strike swap
            if (prev.isLegal() && legalBallsBefore > 0 && legalBallsBefore % 6 == 0) {
                String tmp = striker;
                striker = nonStriker;
                nonStriker = tmp;
            }
        }

        int overNumber = (legalBallsBefore / 6) + 1;
        String bowler = chooseBowler(bowlingPool, overNumber);

        // Overrides from admin request or realistic random delivery
        DeliveryOutcome outcome = (request != null && hasCustomOutcome(request))
                ? outcomeFromRequest(request)
                : generateRandomOutcome(overNumber, match.getOversPerInnings());

        if (request != null && request.batter() != null && !request.batter().isBlank()) {
            striker = request.batter().trim();
        }
        if (request != null && request.bowler() != null && !request.bowler().isBlank()) {
            bowler = request.bowler().trim();
        }

        boolean legal = !"WIDE".equals(outcome.extraType()) && !"NO_BALL".equals(outcome.extraType());
        int totalRuns = outcome.runsOffBat() + outcome.extraRuns();
        int legalBallsAfter = legalBallsBefore + (legal ? 1 : 0);
        int ballInOver = legal ? ((legalBallsAfter - 1) % 6) + 1 : (legalBallsBefore % 6) + 1;
        String oversAfter = MatchStatsService.formatOvers(legalBallsAfter);
        String overLabel = (overNumber - 1) + "." + ballInOver;
        int runsAfter = runsBefore + totalRuns;
        int wicketsAfter = wicketsBefore + (outcome.wicket() ? 1 : 0);

        long nextSeq = Math.max(match.getLastSeq(), ballRepository.findMaxSeqByMatchId(matchId)) + 1;

        BallEntity ball = new BallEntity();
        ball.setMatchId(matchId);
        ball.setSeq(nextSeq);
        ball.setRoundNumber(match.getCurrentRound());
        ball.setInnings(currentInnings);
        ball.setOverNumber(overNumber);
        ball.setBallInOver(ballInOver);
        ball.setOverLabel(overLabel);
        ball.setBatter(striker);
        ball.setNonStriker(nonStriker);
        ball.setBowler(bowler);
        ball.setRunsOffBat(outcome.runsOffBat());
        ball.setExtraRuns(outcome.extraRuns());
        ball.setExtraType(outcome.extraType());
        ball.setTotalRuns(totalRuns);
        ball.setLegal(legal);
        ball.setWicket(outcome.wicket());
        ball.setWicketType(outcome.wicketType());
        ball.setDismissedBatter(outcome.wicket() ? striker : null);
        ball.setScoreAfterRuns(runsAfter);
        ball.setScoreAfterWickets(wicketsAfter);
        ball.setOversAfter(oversAfter);
        ball.setEventTag(computeEventTag(outcome));
        ball.setCommentary(aiService.buildInstantBallCommentary(ball));
        ball.setCommentarySource("grounded-live");

        BallEntity saved = ballRepository.save(ball);
        match.setLastSeq(nextSeq);
        match.setUpdatedAt(Instant.now());

        roundBalls.add(saved);
        innBalls.add(saved);

        // Score predictions when an over completes (6th legal ball)
        boolean overJustCompleted = legal && (legalBallsAfter % 6 == 0);
        if (overJustCompleted) {
            predictionService.scoreCompletedOver(matchId, match.getCurrentRound(), currentInnings, overNumber);
        }

        // Check innings end / match end
        boolean maxOversReached = legalBallsAfter >= match.getOversPerInnings() * 6;
        boolean allOut = wicketsAfter >= 10;
        boolean targetChased = currentInnings == 2 && runsAfter > inn1Runs;

        InningsSummaryEntity summaryToBroadcast = null;
        if (allOut || maxOversReached || targetChased) {
            // If match ends mid-over (all out / target chased), still score predictions for that over if any
            if (!overJustCompleted) {
                predictionService.scoreCompletedOver(matchId, match.getCurrentRound(), currentInnings, overNumber);
            }

            // Generate G2 innings summary (3 highlights)
            String batTeam = currentInnings == 1 ? match.getTeamA() : match.getTeamB();
            String bowlTeam = currentInnings == 1 ? match.getTeamB() : match.getTeamA();
            InningsScore completedInn = statsService.computeInnings(currentInnings, batTeam, bowlTeam, innBalls);
            summaryToBroadcast = saveSummaryIfAbsent(match, completedInn, innBalls);

            if (currentInnings == 1) {
                match.setCurrentInnings(2);
                match.setResultNote(match.getTeamB() + " need " + (runsAfter + 1) + " runs to win");
            } else {
                match.setStatus("COMPLETED");
                if (runsAfter > inn1Runs) {
                    int wktsLeft = Math.max(1, 10 - wicketsAfter);
                    match.setResultNote(match.getTeamB() + " won by " + wktsLeft + " wicket" + (wktsLeft == 1 ? "" : "s"));
                } else if (runsAfter < inn1Runs) {
                    int margin = inn1Runs - runsAfter;
                    match.setResultNote(match.getTeamA() + " won by " + margin + " run" + (margin == 1 ? "" : "s"));
                } else {
                    match.setResultNote("Match tied!");
                }
            }
        } else if (currentInnings == 2) {
            int needed = (inn1Runs + 1) - runsAfter;
            int ballsLeft = Math.max(0, (match.getOversPerInnings() * 6) - legalBallsAfter);
            match.setResultNote(match.getTeamB() + " need " + needed + " runs in " + ballsLeft + " balls");
        }

        matchRepository.save(match);

        ScoreboardSnapshot snapshot = statsService.computeSnapshot(match, roundBalls);
        BallView view = statsService.toBallView(saved, snapshot);
        InningsSummaryEntity finalSummary = summaryToBroadcast;

        // Publish after commit so reconnecting clients querying DB always see the row
        runAfterCommit(() -> {
            matchViewCache.remove(matchId);
            broadcaster.publishBall(view);
            if (finalSummary != null) {
                broadcastSummary(matchId, finalSummary);
            }
            // Non-blocking AI commentary enrichment (M6a)
            enrichCommentaryAsync(saved.getMatchId(), saved.getSeq());
        });

        return view;
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private void enrichCommentaryAsync(String matchId, long seq) {
        aiExecutor.submit(() -> {
            try {
                Optional<BallEntity> opt = ballRepository.findByMatchIdAndSeq(matchId, seq);
                if (opt.isEmpty()) return;
                BallEntity ball = opt.get();
                AiService.LlmReply llm = aiService.generateAiCommentary(ball);
                if (llm == null) return;
                ball.setCommentary(llm.text());
                ball.setCommentarySource(llm.source());
                ballRepository.save(ball);

                Map<String, Object> evt = new LinkedHashMap<>();
                evt.put("type", "commentary");
                evt.put("matchId", matchId);
                evt.put("seq", seq);
                evt.put("commentary", llm.text());
                evt.put("source", llm.source());
                broadcaster.publishEvent(matchId, objectMapper.writeValueAsString(evt));
            } catch (Exception e) {
                log.debug("Async commentary skipped for {}:{}", matchId, seq);
            }
        });
    }

    private InningsSummaryEntity saveSummaryIfAbsent(MatchEntity match, InningsScore inn, List<BallEntity> innBalls) {
        return summaryRepository
                .findByMatchIdAndRoundNumberAndInnings(match.getId(), match.getCurrentRound(), inn.innings())
                .orElseGet(() -> summaryRepository.save(aiService.generateInningsSummary(match, inn, innBalls)));
    }

    private void broadcastSummary(String matchId, InningsSummaryEntity s) {
        try {
            Map<String, Object> evt = new LinkedHashMap<>();
            evt.put("type", "innings_summary");
            evt.put("matchId", matchId);
            evt.put("summary", toSummaryView(s));
            broadcaster.publishEvent(matchId, objectMapper.writeValueAsString(evt));
        } catch (Exception ignored) {
        }
    }

    @Transactional(readOnly = true)
    public List<MatchView> listMatches() {
        List<MatchEntity> all = new ArrayList<>(matchRepository.findAllByOrderByIdAsc());
        all.sort((a, b) -> {
            int rankA = statusRank(a.getStatus());
            int rankB = statusRank(b.getStatus());
            if (rankA != rankB) return Integer.compare(rankA, rankB);
            if ("LIVE".equals(a.getStatus())) {
                if ("demo".equals(a.getId())) return -1;
                if ("demo".equals(b.getId())) return 1;
                return a.getId().compareTo(b.getId());
            }
            Instant timeA = a.getScheduledAt() != null ? a.getScheduledAt() : Instant.EPOCH;
            Instant timeB = b.getScheduledAt() != null ? b.getScheduledAt() : Instant.EPOCH;
            if ("UPCOMING".equals(a.getStatus())) {
                return timeA.compareTo(timeB); // soonest first
            }
            return timeB.compareTo(timeA); // most recent first
        });
        return all.stream()
                .map(m -> matchViewCache.computeIfAbsent(m.getId(), id -> buildMatchView(m)))
                .toList();
    }

    private int statusRank(String status) {
        if ("LIVE".equals(status)) return 0;
        if ("UPCOMING".equals(status)) return 1;
        return 2;
    }

    public MatchView getMatch(String matchId) {
        MatchView cached = matchViewCache.get(matchId);
        if (cached != null) return cached;
        return loadAndCacheMatchView(matchId);
    }

    @Transactional(readOnly = true)
    protected MatchView loadAndCacheMatchView(String matchId) {
        MatchEntity match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));
        MatchView view = buildMatchView(match);
        matchViewCache.put(matchId, view);
        return view;
    }

    public void invalidateMatchCache(String matchId) {
        if (matchId == null) matchViewCache.clear();
        else matchViewCache.remove(matchId);
    }

    @Transactional(readOnly = true)
    public List<BallView> getBallsSince(String matchId, long since) {
        MatchEntity match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));
        long maxSeq = match.getLastSeq();
        long effectiveSince = (since == 0 && maxSeq > 300) ? maxSeq - 300 : since;
        List<BallEntity> missed = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, effectiveSince);
        if (missed.isEmpty()) return List.of();
        List<BallEntity> roundBalls = ballRepository.findByMatchIdAndRoundNumberOrderBySeqAsc(matchId, match.getCurrentRound());
        ScoreboardSnapshot snap = statsService.computeSnapshot(match, roundBalls);
        // Attach full scoreboard snapshot only to the latest ball in a batch to prevent massive JSON bloat
        List<BallView> out = new ArrayList<>(missed.size());
        for (int i = 0; i < missed.size(); i++) {
            ScoreboardSnapshot attach = (i == missed.size() - 1) ? snap : null;
            out.add(statsService.toBallView(missed.get(i), attach));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<InningsSummaryView> getSummaries(String matchId) {
        MatchEntity match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));
        return summaryRepository.findByMatchIdAndRoundNumberOrderByInningsAsc(matchId, match.getCurrentRound())
                .stream()
                .map(this::toSummaryView)
                .toList();
    }

    private MatchView buildMatchView(MatchEntity match) {
        List<BallEntity> roundBalls = ballRepository.findByMatchIdAndRoundNumberOrderBySeqAsc(match.getId(), match.getCurrentRound());
        ScoreboardSnapshot snap = statsService.computeSnapshot(match, roundBalls);
        List<InningsSummaryView> summaries = summaryRepository
                .findByMatchIdAndRoundNumberOrderByInningsAsc(match.getId(), match.getCurrentRound())
                .stream()
                .map(this::toSummaryView)
                .toList();
        return new MatchView(
                match.getId(), match.getTitle(), match.getTeamA(), match.getTeamAShort(),
                match.getTeamB(), match.getTeamBShort(), match.getVenue(), match.getFormat(),
                match.getOversPerInnings(), match.getStatus(), match.getCurrentRound(),
                match.getCurrentInnings(), match.getLastSeq(), match.isAutoSimulate(),
                match.getTossNote(), match.getResultNote(),
                match.getSeriesName(), match.getMatchNumber(), match.getScheduledAt(),
                snap, summaries
        );
    }

    private InningsSummaryView toSummaryView(InningsSummaryEntity s) {
        return new InningsSummaryView(
                s.getRoundNumber(), s.getInnings(), s.getBattingTeam(),
                s.getTotalRuns(), s.getTotalWickets(), s.getOversText(),
                List.of(s.getHighlight1(), s.getHighlight2(), s.getHighlight3()),
                s.getSource(), s.getCreatedAt()
        );
    }

    private boolean hasCustomOutcome(SimulateRequest req) {
        return req.runs() != null || Boolean.TRUE.equals(req.wicket()) || (req.extraType() != null && !req.extraType().isBlank());
    }

    private DeliveryOutcome outcomeFromRequest(SimulateRequest req) {
        String extraType = req.extraType() != null && !req.extraType().isBlank()
                ? req.extraType().trim().toUpperCase(Locale.ROOT)
                : null;
        int runsOffBat = req.runs() != null ? Math.max(0, Math.min(6, req.runs())) : 0;
        int extraRuns = req.extraRuns() != null ? Math.max(0, req.extraRuns()) : 0;
        boolean wicket = Boolean.TRUE.equals(req.wicket());

        if ("WIDE".equals(extraType)) {
            extraRuns = Math.max(1, extraRuns);
            runsOffBat = 0;
        } else if ("NO_BALL".equals(extraType)) {
            extraRuns = Math.max(1, extraRuns);
        } else if ("BYE".equals(extraType) || "LEG_BYE".equals(extraType)) {
            if (extraRuns == 0 && runsOffBat > 0) {
                extraRuns = runsOffBat;
                runsOffBat = 0;
            }
            extraRuns = Math.max(1, extraRuns);
        }
        String wicketType = wicket ? "caught" : null;
        return new DeliveryOutcome(runsOffBat, extraRuns, extraType, wicket, wicketType);
    }

    private DeliveryOutcome generateRandomOutcome(int overNumber, int maxOvers) {
        boolean deathOvers = overNumber > Math.max(1, maxOvers - 4);
        int roll = random.nextInt(100);
        if (roll < 3) {
            return new DeliveryOutcome(0, 1, "WIDE", false, null);
        }
        if (roll < 5) {
            int nbBat = random.nextInt(100) < 35 ? 4 : random.nextInt(2);
            return new DeliveryOutcome(nbBat, 1, "NO_BALL", false, null);
        }
        if (roll < 6) {
            return new DeliveryOutcome(0, 1, "LEG_BYE", false, null);
        }
        if (roll < (deathOvers ? 13 : 11)) {
            String[] types = {"bowled", "caught", "lbw", "caught", "stumped", "run out"};
            return new DeliveryOutcome(0, 0, null, true, types[random.nextInt(types.length)]);
        }
        if (roll < (deathOvers ? 34 : 42)) {
            return new DeliveryOutcome(0, 0, null, false, null);
        }
        if (roll < 72) {
            return new DeliveryOutcome(1, 0, null, false, null);
        }
        if (roll < 82) {
            return new DeliveryOutcome(2, 0, null, false, null);
        }
        if (roll < 84) {
            return new DeliveryOutcome(3, 0, null, false, null);
        }
        if (roll < 94) {
            return new DeliveryOutcome(4, 0, null, false, null);
        }
        return new DeliveryOutcome(6, 0, null, false, null);
    }

    private String computeEventTag(DeliveryOutcome o) {
        if (o.wicket()) return "W";
        if ("WIDE".equals(o.extraType())) return o.extraRuns() > 1 ? o.extraRuns() + "wd" : "wd";
        if ("NO_BALL".equals(o.extraType())) return "nb";
        if ("BYE".equals(o.extraType())) return o.extraRuns() + "b";
        if ("LEG_BYE".equals(o.extraType())) return o.extraRuns() + "lb";
        return String.valueOf(o.runsOffBat());
    }

    private String findNextBatter(List<String> order, Set<String> outPlayers, String striker, String nonStriker) {
        for (String p : order) {
            if (!outPlayers.contains(p) && !p.equals(striker) && !p.equals(nonStriker)) {
                return p;
            }
        }
        return order.get(order.size() - 1);
    }

    private String chooseBowler(List<String> bowlingPool, int overNumber) {
        int idx = (overNumber - 1) % bowlingPool.size();
        return bowlingPool.get(idx);
    }

    private record DeliveryOutcome(int runsOffBat, int extraRuns, String extraType, boolean wicket, String wicketType) {
    }
}
