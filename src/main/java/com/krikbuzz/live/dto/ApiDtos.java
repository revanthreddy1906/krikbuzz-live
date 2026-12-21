package com.krikbuzz.live.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class ApiDtos {

    private ApiDtos() {
    }

    // ---- Auth ----
    public record SignupRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 6, max = 128) String password,
            @NotBlank @Size(min = 1, max = 100) String name
    ) {}

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {}

    public record UserView(Long id, String email, String name, String role) {}

    public record AuthResponse(String token, UserView user) {}

    // ---- Predictions ----
    public record PredictionRequest(
            @Min(1) @Max(2) int innings,
            @Min(1) @Max(50) int over,
            @NotBlank String bucket
    ) {}

    public record PredictionView(
            Long id,
            String matchId,
            int roundNumber,
            Long userId,
            String userName,
            int innings,
            int over,
            String bucket,
            boolean scored,
            Integer actualRuns,
            String actualBucket,
            int points,
            Instant createdAt
    ) {}

    public record LeaderboardEntry(
            int rank,
            Long userId,
            String name,
            int points,
            int exactHits,
            int closeHits,
            int totalPredictions
    ) {}

    // ---- Chat ----
    public record ChatRequest(
            @NotBlank @Size(max = 500) String text
    ) {}

    public record ChatMessageView(
            Long id,
            String matchId,
            Long userId,
            String userName,
            String userRole,
            String text,
            Instant createdAt
    ) {}

    // ---- Ask AI ----
    public record AskRequest(
            @NotBlank @Size(max = 400) String question
    ) {}

    public record AskResponse(
            String answer,
            boolean grounded,
            boolean refused,
            String source,
            List<String> factsUsed
    ) {}

    // ---- Simulate ----
    public record SimulateRequest(
            Integer runs,
            Boolean wicket,
            String extraType,
            Integer extraRuns,
            String batter,
            String bowler,
            Boolean toggleAutoSimulate
    ) {}

    // ---- Ball & Scoreboard ----
    public record BallView(
            String type,
            long seq,
            String matchId,
            int roundNumber,
            int innings,
            int over,
            int ballInOver,
            String overLabel,
            String batter,
            String nonStriker,
            String bowler,
            int runsOffBat,
            int extraRuns,
            String extraType,
            int totalRuns,
            int runs,
            boolean legal,
            boolean wicket,
            String wicketType,
            String dismissedBatter,
            int scoreAfterRuns,
            int scoreAfterWickets,
            String oversAfter,
            String eventTag,
            String commentary,
            String commentarySource,
            Instant createdAt,
            ScoreboardSnapshot scoreboard
    ) {}

    public record BatterStat(
            String name,
            int runs,
            int balls,
            int fours,
            int sixes,
            double strikeRate,
            boolean out,
            String dismissalText,
            boolean onStrike
    ) {}

    public record BowlerStat(
            String name,
            int legalBalls,
            String overs,
            int maidens,
            int runsConceded,
            int wickets,
            double economy,
            boolean current
    ) {}

    public record FallOfWicket(
            int wicketNumber,
            int score,
            String overLabel,
            String batter,
            String wicketType,
            String bowler
    ) {}

    public record InningsScore(
            int innings,
            String battingTeam,
            String bowlingTeam,
            int runs,
            int wickets,
            int legalBalls,
            String overs,
            double runRate,
            int extras,
            int wides,
            int noBalls,
            int byes,
            int legByes,
            int fours,
            int sixes,
            int dots,
            List<BatterStat> batters,
            List<BowlerStat> bowlers,
            List<FallOfWicket> fallOfWickets
    ) {}

    public record ScoreboardSnapshot(
            String matchId,
            int roundNumber,
            int currentInnings,
            int oversPerInnings,
            String status,
            String battingTeam,
            String bowlingTeam,
            int runs,
            int wickets,
            int legalBalls,
            String overs,
            double runRate,
            Integer target,
            Double requiredRunRate,
            Integer ballsRemaining,
            Integer runsNeeded,
            int currentOver,
            int ballsInCurrentOver,
            int nextPredictableOver,
            String currentStriker,
            String currentNonStriker,
            String currentBowler,
            List<String> recentBalls,
            String resultNote,
            InningsScore innings1,
            InningsScore innings2
    ) {}

    public record InningsSummaryView(
            int roundNumber,
            int innings,
            String battingTeam,
            int totalRuns,
            int totalWickets,
            String overs,
            List<String> highlights,
            String source,
            Instant createdAt
    ) {}

    public record MatchView(
            String id,
            String title,
            String teamA,
            String teamAShort,
            String teamB,
            String teamBShort,
            String venue,
            String format,
            int oversPerInnings,
            String status,
            int currentRound,
            int currentInnings,
            long lastSeq,
            boolean autoSimulate,
            String tossNote,
            String resultNote,
            String seriesName,
            String matchNumber,
            Instant scheduledAt,
            ScoreboardSnapshot scoreboard,
            List<InningsSummaryView> summaries
    ) {}
}
