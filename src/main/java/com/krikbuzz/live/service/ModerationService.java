package com.krikbuzz.live.service;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * M5 Chat Moderation:
 * Fast local normalization + abuse/profanity/threat filter runs first,
 * followed by optional LLM moderation when an AI API key is configured.
 * Abusive messages are rejected with HTTP 422 before persistence or broadcast.
 */
@Service
public class ModerationService {

    private static final List<Pattern> BLOCK_PATTERNS = List.of(
            // Strong profanity, slurs, abusive insults (English + common transliterated abuse)
            word("\\b(fuck|fucking|fucked|fucker|motherfucker|mf|stfu|wtf)\\w*"),
            word("\\b(shit|bullshit|asshole|bitch|bastard|dickhead|cunt|slut|whore|prick|wanker)\\w*"),
            word("\\b(nigger|nigga|faggot|fag|retard|retarded|kike|chink)\\w*"),
            word("\\b(idiot|moron|stupid\\s+fan|trash\\s+player|useless\\s+loser|die\\s+in\\s+hell)\\b"),
            word("\\b(kill\\s+yourself|kys|i\\s+will\\s+kill|murder\\s+you|go\\s+die|threat)\\b"),
            word("\\b(madarchod|behenchod|bhenchod|chutiya|gandu|harami|kutta|kamina|bc|mc|bsdk)\\b"),
            word("\\b(scam\\s+link|click\\s+here\\s+free\\s+money|buy\\s+followers)\\b")
    );

    private final AiService aiService;

    public ModerationService(AiService aiService) {
        this.aiService = aiService;
    }

    public ModerationResult checkMessage(String text) {
        if (text == null || text.isBlank()) {
            return new ModerationResult(true, "Empty message", "rule");
        }
        String normalized = normalizeObfuscation(text);
        for (Pattern p : BLOCK_PATTERNS) {
            if (p.matcher(normalized).find()) {
                return new ModerationResult(true, "Abusive or inappropriate language is not allowed in fan chat.", "local-filter");
            }
        }
        // Optional LLM check (never falsely allows something already blocked above)
        OptionalLlmCheck llm = checkWithLlm(text);
        if (llm.blocked()) {
            return new ModerationResult(true, llm.reason(), llm.source());
        }
        return new ModerationResult(false, "clean", llm.source());
    }

    private OptionalLlmCheck checkWithLlm(String text) {
        String prompt = "You are a strict cricket fan chat moderator. Classify if the following fan message contains hate speech, slurs, profanity, harassment, threats, or toxic abuse. " +
                "Respond with ONLY one line: ALLOW or BLOCK: <short reason>. " +
                "Message: \"" + text.replace("\"", "'") + "\"";
        AiService.LlmReply reply = aiService.callLlm(
                "You moderate sports fan chat. Friendly banter like 'what a shot!' or 'oh no dropped catch' is ALLOW. Abuse, insults, slurs, profanity, or threats are BLOCK.",
                prompt
        );
        if (reply == null || reply.text() == null || reply.text().isBlank()) {
            return new OptionalLlmCheck(false, "", "local-filter");
        }
        String out = reply.text().trim();
        if (out.toUpperCase(Locale.ROOT).startsWith("BLOCK")) {
            String reason = out.contains(":") ? out.substring(out.indexOf(':') + 1).trim() : "Blocked by AI moderation.";
            if (reason.isEmpty()) reason = "Blocked by AI moderation.";
            return new OptionalLlmCheck(true, reason, reply.source());
        }
        return new OptionalLlmCheck(false, "", reply.source());
    }

    /**
     * Normalizes simple leetspeak & repeated characters (e.g. "b@st4rd" -> "bastard", "fuuuuck" -> "fuck")
     * so basic obfuscation cannot bypass moderation.
     */
    String normalizeObfuscation(String input) {
        String lower = input.toLowerCase(Locale.ROOT)
                .replace('@', 'a')
                .replace('4', 'a')
                .replace('0', 'o')
                .replace('1', 'i')
                .replace('!', 'i')
                .replace('3', 'e')
                .replace('$', 's')
                .replace('5', 's')
                .replace('*', ' ')
                .replaceAll("[^a-z0-9\\s]", " ");
        // Collapse 3+ repeated letters down to 1 ("fuuuuck" -> "fuck")
        String collapsed = lower.replaceAll("(.)\\1{2,}", "$1");
        return collapsed.replaceAll("\\s+", " ").trim();
    }

    private static Pattern word(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    public record ModerationResult(boolean blocked, String reason, String source) {
    }

    private record OptionalLlmCheck(boolean blocked, String reason, String source) {
    }
}
