package com.krikbuzz.live.service;

import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.dto.ApiDtos.*;
import com.krikbuzz.live.model.BallEntity;
import com.krikbuzz.live.model.InningsSummaryEntity;
import com.krikbuzz.live.model.MatchEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * M6 AI layer + G2 Innings Summary:
 * - Supports Gemini, Groq, and OpenRouter via JDK HttpClient.
 * - Falls back cleanly to a 100% grounded deterministic engine when no API key is set or LLM fails.
 * - Enforces anti-hallucination numeric verification: every number in an LLM answer must exist
 *   in the authoritative database stats snapshot, otherwise we return the verified deterministic answer.
 */
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\b\\d+(?:\\.\\d+)?\\b");

    private final AppProperties.Ai aiProps;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public AiService(AppProperties properties, ObjectMapper objectMapper) {
        this.aiProps = properties.getAi();
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, aiProps.getTimeoutMs())))
                .build();
    }

    // -------------------------------------------------------------------------
    // M6(a): Instant grounded commentary (never blocks live feed)
    // -------------------------------------------------------------------------

    public String buildInstantBallCommentary(BallEntity b) {
        if (b.isWicket()) {
            String wt = b.getWicketType() != null ? b.getWicketType().toUpperCase(Locale.ROOT) : "OUT";
            return String.format("WICKET! %s is %s by %s at %s — score moves to %d/%d (%s ov).",
                    b.getDismissedBatter() != null ? b.getDismissedBatter() : b.getBatter(),
                    wt.toLowerCase(Locale.ROOT), b.getBowler(), b.getOverLabel(),
                    b.getScoreAfterRuns(), b.getScoreAfterWickets(), b.getOversAfter());
        }
        if ("WIDE".equals(b.getExtraType())) {
            return String.format("%s strays down the line for a wide (%d extra run%s). %d/%d (%s ov).",
                    b.getBowler(), b.getExtraRuns(), b.getExtraRuns() == 1 ? "" : "s",
                    b.getScoreAfterRuns(), b.getScoreAfterWickets(), b.getOversAfter());
        }
        if ("NO_BALL".equals(b.getExtraType())) {
            return String.format("No ball from %s! %s scores %d total run%s off the delivery. %d/%d (%s ov).",
                    b.getBowler(), b.getBatter(), b.getTotalRuns(), b.getTotalRuns() == 1 ? "" : "s",
                    b.getScoreAfterRuns(), b.getScoreAfterWickets(), b.getOversAfter());
        }
        if (b.getRunsOffBat() == 6) {
            return String.format("SIX! %s launches %s over the ropes! Score climbs to %d/%d (%s ov).",
                    b.getBatter(), b.getBowler(), b.getScoreAfterRuns(), b.getScoreAfterWickets(), b.getOversAfter());
        }
        if (b.getRunsOffBat() == 4) {
            return String.format("FOUR! %s finds the boundary off %s. %d/%d (%s ov).",
                    b.getBatter(), b.getBowler(), b.getScoreAfterRuns(), b.getScoreAfterWickets(), b.getOversAfter());
        }
        if (b.getTotalRuns() == 0) {
            return String.format("Dot ball. Tight line from %s to %s. %d/%d (%s ov).",
                    b.getBowler(), b.getBatter(), b.getScoreAfterRuns(), b.getScoreAfterWickets(), b.getOversAfter());
        }
        return String.format("%s picks up %d run%s off %s. %d/%d (%s ov).",
                b.getBatter(), b.getTotalRuns(), b.getTotalRuns() == 1 ? "" : "s",
                b.getBowler(), b.getScoreAfterRuns(), b.getScoreAfterWickets(), b.getOversAfter());
    }

    public LlmReply generateAiCommentary(BallEntity b) {
        if (!aiProps.hasAnyProvider()) {
            return null;
        }
        String ballFact = String.format(
                "over=%s, batter=%s, bowler=%s, runsOffBat=%d, extraType=%s, extraRuns=%d, totalRuns=%d, wicket=%s, wicketType=%s, scoreAfter=%d/%d, oversAfter=%s",
                b.getOverLabel(), b.getBatter(), b.getBowler(), b.getRunsOffBat(),
                b.getExtraType() == null ? "none" : b.getExtraType(), b.getExtraRuns(),
                b.getTotalRuns(), b.isWicket(), b.getWicketType() == null ? "none" : b.getWicketType(),
                b.getScoreAfterRuns(), b.getScoreAfterWickets(), b.getOversAfter()
        );
        LlmReply reply = callLlm(
                "You are an exciting live cricket commentator. Write EXACTLY one crisp sentence (max 22 words) describing ONLY the ball data provided. Never invent shot zones, speeds, weather, crowds, or numbers not in the data.",
                "Ball data: " + ballFact
        );
        if (reply == null || reply.text() == null || reply.text().isBlank()) {
            return null;
        }
        String clean = reply.text().replace("\n", " ").trim();
        // Verify no fabricated numbers were introduced by the LLM
        if (!allNumbersAllowed(clean, ballFact)) {
            log.debug("Rejected LLM commentary with ungrounded numbers: {}", clean);
            return null;
        }
        return new LlmReply(clean, reply.source());
    }

    // -------------------------------------------------------------------------
    // M6(b): Grounded "Ask the match" Q&A with anti-hallucination guardrail
    // -------------------------------------------------------------------------

    public AskResponse askMatch(MatchEntity match, ScoreboardSnapshot snap, List<BallEntity> roundBalls, String question) {
        String q = question.trim();
        String ql = q.toLowerCase(Locale.ROOT);

        // 1. Refuse clearly out-of-scope questions that match data cannot answer
        if (isOutOfScopeQuestion(ql)) {
            return new AskResponse(
                    "I can only answer questions using the stored match data for " + match.getTitle() +
                            ". I don't have data to answer \"" + q + "\".",
                    true, true, "guardrail-refusal", List.of("out_of_scope")
            );
        }

        // 2. Build authoritative facts from stored DB balls
        MatchFacts facts = buildFacts(match, snap, roundBalls);

        if (roundBalls.isEmpty()) {
            return new AskResponse(
                    "No deliveries have been bowled yet in " + match.getTitle() + " (" + match.getTeamA() + " vs " + match.getTeamB() + ").",
                    true, false, "grounded-data", List.of("balls=0")
            );
        }

        // 3. Deterministic exact answer first
        AskResponse deterministic = answerDeterministically(ql, match, snap, roundBalls, facts);

        // 4. If LLM is configured and the question is in-scope (not refused), optionally enrich with strict numeric verification
        if (aiProps.hasAnyProvider() && !deterministic.refused()) {
            String contextJson = buildFactsContext(match, snap, facts);
            LlmReply llm = callLlm(
                    "You are Krikbuzz Live's grounded cricket Q&A assistant. Answer in 1-2 concise sentences using ONLY the provided match facts JSON. " +
                            "NEVER invent any number, player, stat, or future outcome. If the provided facts cannot answer the question, reply exactly: REFUSE",
                    "Match facts:\n" + contextJson + "\n\nQuestion: " + q
            );
            if (llm != null && llm.text() != null && !llm.text().isBlank()) {
                String out = llm.text().trim();
                if (out.equalsIgnoreCase("REFUSE") || out.toUpperCase(Locale.ROOT).startsWith("REFUSE")) {
                    return new AskResponse(
                            "I cannot answer that from the stored match data for " + match.getTitle() + ".",
                            true, true, llm.source(), facts.factLabels
                    );
                }
                if (allNumbersAllowed(out, contextJson)) {
                    return new AskResponse(out, true, false, llm.source(), facts.factLabels);
                }
                log.info("Guardrail caught ungrounded number in LLM Q&A response; returning verified answer.");
            }
        }

        return deterministic;
    }

    // -------------------------------------------------------------------------
    // G2: AI Innings Summary with 3 highlights
    // -------------------------------------------------------------------------

    public InningsSummaryEntity generateInningsSummary(MatchEntity match, InningsScore inn, List<BallEntity> innBalls) {
        BatterStat topBatter = inn.batters().stream()
                .max(Comparator.comparingInt(BatterStat::runs).thenComparing(BatterStat::strikeRate))
                .orElse(null);
        BowlerStat topBowler = inn.bowlers().stream()
                .max(Comparator.comparingInt(BowlerStat::wickets)
                        .thenComparing(Comparator.comparingInt(BowlerStat::runsConceded).reversed()))
                .orElse(null);

        String h1 = String.format("%s finished on %d/%d in %s overs (RR %.2f) with %d fours and %d sixes.",
                inn.battingTeam(), inn.runs(), inn.wickets(), inn.overs(), inn.runRate(), inn.fours(), inn.sixes());
        String h2 = topBatter != null
                ? String.format("Top scorer: %s with %d off %d balls (SR %.1f, %d×4, %d×6).",
                        topBatter.name(), topBatter.runs(), topBatter.balls(), topBatter.strikeRate(), topBatter.fours(), topBatter.sixes())
                : "No batting highlights recorded.";
        String h3 = topBowler != null
                ? String.format("Pick of the bowlers: %s with %d/%d in %s overs (Econ %.2f).",
                        topBowler.name(), topBowler.wickets(), topBowler.runsConceded(), topBowler.overs(), topBowler.economy())
                : "No bowling highlights recorded.";
        String source = "grounded-engine";

        if (aiProps.hasAnyProvider()) {
            String context = h1 + " " + h2 + " " + h3 + " Extras: " + inn.extras() + ", Dots: " + inn.dots();
            LlmReply reply = callLlm(
                    "Summarize this cricket innings in EXACTLY 3 short bullet lines separated by newline. Use ONLY numbers from the context.",
                    context
            );
            if (reply != null && reply.text() != null && allNumbersAllowed(reply.text(), context)) {
                List<String> lines = Arrays.stream(reply.text().split("\\r?\\n"))
                        .map(l -> l.replaceFirst("^[-*•\\d.)\\s]+", "").trim())
                        .filter(l -> !l.isEmpty())
                        .toList();
                if (lines.size() >= 3) {
                    h1 = truncate(lines.get(0), 380);
                    h2 = truncate(lines.get(1), 380);
                    h3 = truncate(lines.get(2), 380);
                    source = reply.source();
                }
            }
        }

        InningsSummaryEntity summary = new InningsSummaryEntity();
        summary.setMatchId(match.getId());
        summary.setRoundNumber(match.getCurrentRound());
        summary.setInnings(inn.innings());
        summary.setBattingTeam(inn.battingTeam());
        summary.setTotalRuns(inn.runs());
        summary.setTotalWickets(inn.wickets());
        summary.setOversText(inn.overs());
        summary.setHighlight1(h1);
        summary.setHighlight2(h2);
        summary.setHighlight3(h3);
        summary.setSource(source);
        return summary;
    }

    // -------------------------------------------------------------------------
    // Internal deterministic Q&A + anti-hallucination helpers
    // -------------------------------------------------------------------------

    private boolean isOutOfScopeQuestion(String ql) {
        String[] forbiddenTopics = {
                "world cup", "weather", "rain tomorrow", "who will win", "predict who",
                "salary", "net worth", "girlfriend", "wife", "age of", "birthday",
                "politics", "president", "stock", "bitcoin", "recipe", "capital of",
                "last year", "next match", "stadium capacity", "ticket price", "umpires name"
        };
        for (String topic : forbiddenTopics) {
            if (ql.contains(topic)) return true;
        }
        return false;
    }

    private AskResponse answerDeterministically(
            String ql, MatchEntity match, ScoreboardSnapshot snap, List<BallEntity> roundBalls, MatchFacts facts
    ) {
        // Top scorer / highest runs / leading batter
        if (containsAny(ql, "top scorer", "highest scorer", "most runs", "leading run", "top batter", "best batter", "orange cap")) {
            if (facts.topBatter == null) {
                return refusal("No batting statistics are available yet.", facts);
            }
            return new AskResponse(
                    String.format("%s is the top scorer with %d run%s off %d ball%s (%d four%s, %d six%s, strike rate %.2f).",
                            facts.topBatter.name(),
                            facts.topBatter.runs(), facts.topBatter.runs() == 1 ? "" : "s",
                            facts.topBatter.balls(), facts.topBatter.balls() == 1 ? "" : "s",
                            facts.topBatter.fours(), facts.topBatter.fours() == 1 ? "" : "s",
                            facts.topBatter.sixes(), facts.topBatter.sixes() == 1 ? "" : "es",
                            facts.topBatter.strikeRate()),
                    true, false, "grounded-data", facts.factLabels
            );
        }

        // Most wickets / best bowler / top bowler
        if (containsAny(ql, "top bowler", "best bowler", "most wickets", "leading wicket", "purple cap", "highest wicket")) {
            if (facts.topBowler == null) {
                return refusal("No bowling statistics are available yet.", facts);
            }
            return new AskResponse(
                    String.format("%s leads the bowling with %d wicket%s for %d runs in %s overs (economy %.2f).",
                            facts.topBowler.name(), facts.topBowler.wickets(),
                            facts.topBowler.wickets() == 1 ? "" : "s",
                            facts.topBowler.runsConceded(), facts.topBowler.overs(), facts.topBowler.economy()),
                    true, false, "grounded-data", facts.factLabels
            );
        }

        // Current score / overs / run rate / status
        if (containsAny(ql, "score", "run rate", "crr", "rrr", "target", "how many overs", "status", "summary", "overs")) {
            StringBuilder sb = new StringBuilder();
            sb.append(String.format("%s are %d/%d in %s overs (run rate %.2f).",
                    snap.battingTeam(), snap.runs(), snap.wickets(), snap.overs(), snap.runRate()));
            if (snap.target() != null && snap.runsNeeded() != null && snap.ballsRemaining() != null) {
                sb.append(String.format(" Target is %d; need %d runs in %d balls (RRR %.2f).",
                        snap.target(), snap.runsNeeded(), snap.ballsRemaining(),
                        snap.requiredRunRate() == null ? 0.0 : snap.requiredRunRate()));
            }
            if (snap.currentStriker() != null && snap.currentBowler() != null) {
                sb.append(String.format(" At the crease: %s and %s; bowling: %s.",
                        snap.currentStriker(), snap.currentNonStriker(), snap.currentBowler()));
            }
            return new AskResponse(sb.toString(), true, false, "grounded-data", facts.factLabels);
        }

        // Boundaries (fours / sixes)
        if (containsAny(ql, "six", "four", "boundar")) {
            return new AskResponse(
                    String.format("In the current innings, %s have hit %d four%s and %d six%s (%d total boundaries).",
                            snap.battingTeam(), facts.active.fours(), facts.active.fours() == 1 ? "" : "s",
                            facts.active.sixes(), facts.active.sixes() == 1 ? "" : "es",
                            facts.active.fours() + facts.active.sixes()),
                    true, false, "grounded-data", facts.factLabels
            );
        }

        // Extras
        if (containsAny(ql, "extra", "wide", "no ball", "bye")) {
            return new AskResponse(
                    String.format("%s have received %d extras (%d wides, %d no-balls, %d byes, %d leg-byes).",
                            snap.battingTeam(), facts.active.extras(), facts.active.wides(),
                            facts.active.noBalls(), facts.active.byes(), facts.active.legByes()),
                    true, false, "grounded-data", facts.factLabels
            );
        }

        // Wickets / fall of wickets
        if (containsAny(ql, "wicket", "out", "dismiss")) {
            if (facts.active.fallOfWickets().isEmpty()) {
                return new AskResponse(
                        String.format("No wickets have fallen yet for %s (%d/0 in %s overs).",
                                snap.battingTeam(), snap.runs(), snap.overs()),
                        true, false, "grounded-data", facts.factLabels
                );
            }
            FallOfWicket last = facts.active.fallOfWickets().get(facts.active.fallOfWickets().size() - 1);
            return new AskResponse(
                    String.format("%d wicket%s have fallen. Latest dismissal: %s (%s b %s) at %d in over %s.",
                            snap.wickets(), snap.wickets() == 1 ? "" : "s",
                            last.batter(), last.wicketType(), last.bowler(), last.score(), last.overLabel()),
                    true, false, "grounded-data", facts.factLabels
            );
        }

        // Last ball / latest delivery
        if (containsAny(ql, "last ball", "latest", "previous ball", "what happened")) {
            BallEntity last = roundBalls.get(roundBalls.size() - 1);
            return new AskResponse(
                    String.format("Latest ball (seq %d, %s): %s", last.getSeq(), last.getOverLabel(), last.getCommentary()),
                    true, false, "grounded-data", facts.factLabels
            );
        }

        // Specific player mentioned?
        for (BatterStat bs : facts.allBatters) {
            if (ql.contains(bs.name().toLowerCase(Locale.ROOT))) {
                return new AskResponse(
                        String.format("%s: %d runs off %d balls (%d×4, %d×6, SR %.2f, %s).",
                                bs.name(), bs.runs(), bs.balls(), bs.fours(), bs.sixes(), bs.strikeRate(), bs.dismissalText()),
                        true, false, "grounded-data", facts.factLabels
                );
            }
        }
        for (BowlerStat bw : facts.allBowlers) {
            if (ql.contains(bw.name().toLowerCase(Locale.ROOT))) {
                return new AskResponse(
                        String.format("%s (bowling): %s overs, %d maiden%s, %d runs, %d wicket%s (economy %.2f).",
                                bw.name(), bw.overs(), bw.maidens(), bw.maidens() == 1 ? "" : "s",
                                bw.runsConceded(), bw.wickets(), bw.wickets() == 1 ? "" : "s", bw.economy()),
                        true, false, "grounded-data", facts.factLabels
                );
            }
        }

        // Honest refusal when stored match data cannot answer
        return new AskResponse(
                "I can only answer questions supported by the stored match data (score, overs, run rate, top scorer, top bowler, wickets, boundaries, extras, last ball, or player stats for " +
                        match.getTitle() + "). I don't have the data to answer that specific question.",
                true, true, "guardrail-refusal", facts.factLabels
        );
    }

    private AskResponse refusal(String msg, MatchFacts facts) {
        return new AskResponse(msg, true, true, "guardrail-refusal", facts.factLabels);
    }

    private MatchFacts buildFacts(MatchEntity match, ScoreboardSnapshot snap, List<BallEntity> roundBalls) {
        InningsScore active = snap.currentInnings() == 2 ? snap.innings2() : snap.innings1();
        List<BatterStat> allBatters = new ArrayList<>();
        allBatters.addAll(snap.innings1().batters());
        allBatters.addAll(snap.innings2().batters());

        List<BowlerStat> allBowlers = new ArrayList<>();
        allBowlers.addAll(snap.innings1().bowlers());
        allBowlers.addAll(snap.innings2().bowlers());

        BatterStat topBatter = allBatters.stream()
                .max(Comparator.comparingInt(BatterStat::runs).thenComparing(BatterStat::strikeRate))
                .orElse(null);
        BowlerStat topBowler = allBowlers.stream()
                .max(Comparator.comparingInt(BowlerStat::wickets)
                        .thenComparing(Comparator.comparingInt(BowlerStat::runsConceded).reversed()))
                .orElse(null);

        List<String> labels = new ArrayList<>();
        labels.add("score=" + snap.runs() + "/" + snap.wickets());
        labels.add("overs=" + snap.overs());
        labels.add("balls_stored=" + roundBalls.size());
        if (topBatter != null) labels.add("top_scorer=" + topBatter.name() + "(" + topBatter.runs() + ")");
        if (topBowler != null) labels.add("top_bowler=" + topBowler.name() + "(" + topBowler.wickets() + "w)");
        return new MatchFacts(active, allBatters, allBowlers, topBatter, topBowler, labels);
    }

    private String buildFactsContext(MatchEntity match, ScoreboardSnapshot snap, MatchFacts facts) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("match", match.getTitle());
        ctx.put("battingTeam", snap.battingTeam());
        ctx.put("bowlingTeam", snap.bowlingTeam());
        ctx.put("score", snap.runs() + "/" + snap.wickets());
        ctx.put("runs", snap.runs());
        ctx.put("wickets", snap.wickets());
        ctx.put("overs", snap.overs());
        ctx.put("runRate", snap.runRate());
        if (snap.target() != null) ctx.put("target", snap.target());
        if (snap.runsNeeded() != null) ctx.put("runsNeeded", snap.runsNeeded());
        if (snap.ballsRemaining() != null) ctx.put("ballsRemaining", snap.ballsRemaining());
        if (snap.requiredRunRate() != null) ctx.put("requiredRunRate", snap.requiredRunRate());
        ctx.put("fours", facts.active.fours());
        ctx.put("sixes", facts.active.sixes());
        ctx.put("extras", facts.active.extras());
        ctx.put("batters", facts.allBatters);
        ctx.put("bowlers", facts.allBowlers);
        ctx.put("fallOfWickets", facts.active.fallOfWickets());
        return objectMapper.writeValueAsString(ctx);
    }

    boolean allNumbersAllowed(String candidateText, String sourceFacts) {
        Set<String> allowed = extractNormalizedNumbers(sourceFacts);
        Set<String> produced = extractNormalizedNumbers(candidateText);
        for (String num : produced) {
            if (!allowed.contains(num)) {
                return false;
            }
        }
        return true;
    }

    private Set<String> extractNormalizedNumbers(String text) {
        Set<String> nums = new HashSet<>();
        Matcher m = NUMBER_PATTERN.matcher(text);
        while (m.find()) {
            String raw = m.group();
            nums.add(raw);
            try {
                double d = Double.parseDouble(raw);
                if (d == Math.rint(d)) {
                    nums.add(String.valueOf((long) d));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return nums;
    }

    private boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }

    private String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    // -------------------------------------------------------------------------
    // Pluggable LLM HTTP Client (Gemini / Groq / OpenRouter)
    // -------------------------------------------------------------------------

    public LlmReply callLlm(String systemPrompt, String userPrompt) {
        if (notBlank(aiProps.getGeminiApiKey())) {
            LlmReply r = callGemini(systemPrompt, userPrompt);
            if (r != null) return r;
        }
        if (notBlank(aiProps.getGroqApiKey())) {
            LlmReply r = callOpenAiCompatible(
                    "https://api.groq.com/openai/v1/chat/completions",
                    aiProps.getGroqApiKey(), aiProps.getGroqModel(), "groq", systemPrompt, userPrompt);
            if (r != null) return r;
        }
        if (notBlank(aiProps.getOpenrouterApiKey())) {
            LlmReply r = callOpenAiCompatible(
                    "https://openrouter.ai/api/v1/chat/completions",
                    aiProps.getOpenrouterApiKey(), aiProps.getOpenrouterModel(), "openrouter", systemPrompt, userPrompt);
            if (r != null) return r;
        }
        return null;
    }

    private LlmReply callGemini(String systemPrompt, String userPrompt) {
        try {
            String url = "https://generativelanguage.googleapis.com/v1beta/models/"
                    + aiProps.getGeminiModel() + ":generateContent?key=" + aiProps.getGeminiApiKey();
            Map<String, Object> body = Map.of(
                    "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                    "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt)))),
                    "generationConfig", Map.of("temperature", 0.2, "maxOutputTokens", 140)
            );
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofMillis(aiProps.getTimeoutMs()))
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(resp.body());
                String text = root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText("");
                if (!text.isBlank()) return new LlmReply(text.trim(), "gemini");
            }
        } catch (Exception e) {
            log.debug("Gemini call failed (falling back): {}", e.getMessage());
        }
        return null;
    }

    private LlmReply callOpenAiCompatible(
            String endpoint, String apiKey, String model, String source, String systemPrompt, String userPrompt
    ) {
        try {
            Map<String, Object> body = Map.of(
                    "model", model,
                    "temperature", 0.2,
                    "max_tokens", 140,
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", userPrompt)
                    )
            );
            HttpRequest req = HttpRequest.newBuilder(URI.create(endpoint))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .timeout(Duration.ofMillis(aiProps.getTimeoutMs()))
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                JsonNode root = objectMapper.readTree(resp.body());
                String text = root.path("choices").path(0).path("message").path("content").asText("");
                if (!text.isBlank()) return new LlmReply(text.trim(), source);
            }
        } catch (Exception e) {
            log.debug("{} call failed (falling back): {}", source, e.getMessage());
        }
        return null;
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    public record LlmReply(String text, String source) {
    }

    private record MatchFacts(
            InningsScore active,
            List<BatterStat> allBatters,
            List<BowlerStat> allBowlers,
            BatterStat topBatter,
            BowlerStat topBowler,
            List<String> factLabels
    ) {
    }
}
