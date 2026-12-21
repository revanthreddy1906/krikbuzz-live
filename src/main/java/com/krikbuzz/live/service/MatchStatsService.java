package com.krikbuzz.live.service;

import com.krikbuzz.live.dto.ApiDtos.*;
import com.krikbuzz.live.model.BallEntity;
import com.krikbuzz.live.model.MatchEntity;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Single source of truth for computing exact cricket scoreboards, overs (legal balls only),
 * run rates, batting/bowling cards, and grounded stats directly from persisted ball rows.
 */
@Service
public class MatchStatsService {

    public static String formatOvers(int legalBalls) {
        int completedOvers = legalBalls / 6;
        int balls = legalBalls % 6;
        return completedOvers + "." + balls;
    }

    public static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public static String bucketForRuns(int runs) {
        if (runs <= 5) return "0-5";
        if (runs <= 10) return "6-10";
        return "11+";
    }

    public static int bucketIndex(String bucket) {
        return switch (bucket) {
            case "0-5" -> 0;
            case "6-10" -> 1;
            case "11+" -> 2;
            default -> -1;
        };
    }

    public static boolean isValidBucket(String bucket) {
        return bucketIndex(bucket) >= 0;
    }

    public ScoreboardSnapshot computeSnapshot(MatchEntity match, List<BallEntity> roundBalls) {
        List<BallEntity> inn1Balls = new ArrayList<>();
        List<BallEntity> inn2Balls = new ArrayList<>();
        for (BallEntity b : roundBalls) {
            if (b.getInnings() == 1) inn1Balls.add(b);
            else if (b.getInnings() == 2) inn2Balls.add(b);
        }

        InningsScore inn1 = computeInnings(1, match.getTeamA(), match.getTeamB(), inn1Balls);
        InningsScore inn2 = computeInnings(2, match.getTeamB(), match.getTeamA(), inn2Balls);

        int currentInnings = match.getCurrentInnings();
        InningsScore active = currentInnings == 2 ? inn2 : inn1;
        List<BallEntity> activeBalls = currentInnings == 2 ? inn2Balls : inn1Balls;

        Integer target = null;
        Double requiredRunRate = null;
        Integer ballsRemaining = null;
        Integer runsNeeded = null;

        if (currentInnings == 2) {
            target = inn1.runs() + 1;
            int totalLegalBalls = match.getOversPerInnings() * 6;
            ballsRemaining = Math.max(0, totalLegalBalls - inn2.legalBalls());
            runsNeeded = Math.max(0, target - inn2.runs());
            if (ballsRemaining > 0 && runsNeeded > 0) {
                requiredRunRate = round2((runsNeeded * 6.0) / ballsRemaining);
            } else {
                requiredRunRate = 0.0;
            }
        }

        int completedOvers = active.legalBalls() / 6;
        int ballsInCurrentOver = active.legalBalls() % 6;
        int currentOver = Math.min(match.getOversPerInnings(), completedOvers + 1);
        // If ballsInCurrentOver == 0, currentOver hasn't started yet so fans can still predict it.
        // Once 1+ legal ball is bowled in currentOver, it's locked and nextPredictableOver is currentOver + 1.
        int nextPredictableOver = ballsInCurrentOver == 0 ? completedOvers + 1 : completedOvers + 2;

        String striker = null;
        String nonStriker = null;
        String bowler = null;
        if (!activeBalls.isEmpty()) {
            BallEntity last = activeBalls.get(activeBalls.size() - 1);
            striker = last.getBatter();
            nonStriker = last.getNonStriker();
            bowler = last.getBowler();
        }

        List<String> recent = new ArrayList<>();
        int start = Math.max(0, activeBalls.size() - 12);
        for (int i = start; i < activeBalls.size(); i++) {
            recent.add(activeBalls.get(i).getEventTag());
        }

        return new ScoreboardSnapshot(
                match.getId(),
                match.getCurrentRound(),
                currentInnings,
                match.getOversPerInnings(),
                match.getStatus(),
                active.battingTeam(),
                active.bowlingTeam(),
                active.runs(),
                active.wickets(),
                active.legalBalls(),
                active.overs(),
                active.runRate(),
                target,
                requiredRunRate,
                ballsRemaining,
                runsNeeded,
                currentOver,
                ballsInCurrentOver,
                nextPredictableOver,
                striker,
                nonStriker,
                bowler,
                recent,
                match.getResultNote(),
                inn1,
                inn2
        );
    }

    public InningsScore computeInnings(int inningsNumber, String battingTeam, String bowlingTeam, List<BallEntity> balls) {
        int runs = 0;
        int wickets = 0;
        int legalBalls = 0;
        int wides = 0;
        int noBalls = 0;
        int byes = 0;
        int legByes = 0;
        int fours = 0;
        int sixes = 0;
        int dots = 0;

        Map<String, MutableBatter> batterMap = new LinkedHashMap<>();
        Map<String, MutableBowler> bowlerMap = new LinkedHashMap<>();
        Map<Integer, int[]> overRuns = new LinkedHashMap<>(); // over -> [runs, legalBalls]
        Map<Integer, String> overBowler = new HashMap<>();
        List<FallOfWicket> fow = new ArrayList<>();

        String lastStriker = null;
        String lastBowler = null;

        for (BallEntity b : balls) {
            runs += b.getTotalRuns();
            if (b.isLegal()) {
                legalBalls++;
            }
            String extraType = b.getExtraType();
            if ("WIDE".equals(extraType)) wides += b.getExtraRuns();
            else if ("NO_BALL".equals(extraType)) noBalls += b.getExtraRuns();
            else if ("BYE".equals(extraType)) byes += b.getExtraRuns();
            else if ("LEG_BYE".equals(extraType)) legByes += b.getExtraRuns();

            if (b.getRunsOffBat() == 4) fours++;
            if (b.getRunsOffBat() == 6) sixes++;
            if (b.isLegal() && b.getTotalRuns() == 0 && !b.isWicket()) dots++;

            // Batter stats
            MutableBatter batter = batterMap.computeIfAbsent(b.getBatter(), MutableBatter::new);
            batterMap.computeIfAbsent(b.getNonStriker(), MutableBatter::new);
            if (!"WIDE".equals(extraType)) {
                batter.balls++;
                batter.runs += b.getRunsOffBat();
                if (b.getRunsOffBat() == 4) batter.fours++;
                if (b.getRunsOffBat() == 6) batter.sixes++;
            }

            // Bowler stats
            MutableBowler bowler = bowlerMap.computeIfAbsent(b.getBowler(), MutableBowler::new);
            if (b.isLegal()) {
                bowler.legalBalls++;
            }
            int bowlerRuns = b.getRunsOffBat();
            if ("WIDE".equals(extraType) || "NO_BALL".equals(extraType)) {
                bowlerRuns += b.getExtraRuns();
            }
            bowler.runsConceded += bowlerRuns;

            // Track maidens per completed over
            int[] ov = overRuns.computeIfAbsent(b.getOverNumber(), k -> new int[]{0, 0});
            ov[0] += bowlerRuns;
            if (b.isLegal()) ov[1]++;
            overBowler.put(b.getOverNumber(), b.getBowler());

            if (b.isWicket()) {
                wickets++;
                String dismissedName = b.getDismissedBatter() != null ? b.getDismissedBatter() : b.getBatter();
                MutableBatter dismissed = batterMap.computeIfAbsent(dismissedName, MutableBatter::new);
                dismissed.out = true;
                String wt = b.getWicketType() != null ? b.getWicketType().toLowerCase() : "out";
                dismissed.dismissalText = wt.contains("run") ? wt : wt + " b " + b.getBowler();
                if (!wt.contains("run")) {
                    bowler.wickets++;
                }
                fow.add(new FallOfWicket(wickets, runs, formatOvers(legalBalls), dismissedName, wt, b.getBowler()));
            }

            lastStriker = b.getBatter();
            lastBowler = b.getBowler();
        }

        // Compute maidens
        for (Map.Entry<Integer, int[]> e : overRuns.entrySet()) {
            int[] ov = e.getValue();
            if (ov[1] == 6 && ov[0] == 0) {
                String bName = overBowler.get(e.getKey());
                MutableBowler mb = bowlerMap.get(bName);
                if (mb != null) mb.maidens++;
            }
        }

        double runRate = legalBalls > 0 ? round2((runs * 6.0) / legalBalls) : 0.0;
        int extras = wides + noBalls + byes + legByes;

        List<BatterStat> batters = new ArrayList<>();
        for (MutableBatter mb : batterMap.values()) {
            double sr = mb.balls > 0 ? round2((mb.runs * 100.0) / mb.balls) : 0.0;
            batters.add(new BatterStat(
                    mb.name, mb.runs, mb.balls, mb.fours, mb.sixes, sr,
                    mb.out, mb.out ? mb.dismissalText : "not out",
                    !mb.out && mb.name.equals(lastStriker)
            ));
        }

        List<BowlerStat> bowlers = new ArrayList<>();
        for (MutableBowler mb : bowlerMap.values()) {
            double econ = mb.legalBalls > 0 ? round2((mb.runsConceded * 6.0) / mb.legalBalls) : 0.0;
            bowlers.add(new BowlerStat(
                    mb.name, mb.legalBalls, formatOvers(mb.legalBalls), mb.maidens,
                    mb.runsConceded, mb.wickets, econ,
                    mb.name.equals(lastBowler)
            ));
        }

        return new InningsScore(
                inningsNumber, battingTeam, bowlingTeam,
                runs, wickets, legalBalls, formatOvers(legalBalls), runRate,
                extras, wides, noBalls, byes, legByes, fours, sixes, dots,
                batters, bowlers, fow
        );
    }

    public BallView toBallView(BallEntity b, ScoreboardSnapshot scoreboard) {
        return new BallView(
                "ball",
                b.getSeq(),
                b.getMatchId(),
                b.getRoundNumber(),
                b.getInnings(),
                b.getOverNumber(),
                b.getBallInOver(),
                b.getOverLabel(),
                b.getBatter(),
                b.getNonStriker(),
                b.getBowler(),
                b.getRunsOffBat(),
                b.getExtraRuns(),
                b.getExtraType(),
                b.getTotalRuns(),
                b.getTotalRuns(),
                b.isLegal(),
                b.isWicket(),
                b.getWicketType(),
                b.getDismissedBatter(),
                b.getScoreAfterRuns(),
                b.getScoreAfterWickets(),
                b.getOversAfter(),
                b.getEventTag(),
                b.getCommentary(),
                b.getCommentarySource(),
                b.getCreatedAt(),
                scoreboard
        );
    }

    private static final class MutableBatter {
        final String name;
        int runs;
        int balls;
        int fours;
        int sixes;
        boolean out;
        String dismissalText = "";

        MutableBatter(String name) {
            this.name = name;
        }
    }

    private static final class MutableBowler {
        final String name;
        int legalBalls;
        int maidens;
        int runsConceded;
        int wickets;

        MutableBowler(String name) {
            this.name = name;
        }
    }
}
