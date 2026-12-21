package com.krikbuzz.live.security;

import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.model.Role;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class JwtService {

    private static final String HMAC_ALG = "HmacSHA256";
    private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";

    private final byte[] secretBytes;
    private final long expirationSeconds;
    private final ObjectMapper objectMapper;

    public JwtService(AppProperties properties, ObjectMapper objectMapper) {
        String secret = properties.getJwt().getSecret();
        if (secret == null || secret.isBlank()) {
            // Generate a fresh ephemeral secret if unset (production hosts MUST set JWT_SECRET env var)
            byte[] randomKey = new byte[32];
            new java.security.SecureRandom().nextBytes(randomKey);
            this.secretBytes = randomKey;
        } else if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("app.jwt.secret must be at least 32 bytes");
        } else {
            this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        }
        this.expirationSeconds = properties.getJwt().getExpirationSeconds();
        this.objectMapper = objectMapper;
    }

    public String generateToken(AuthUser user) {
        try {
            long now = Instant.now().getEpochSecond();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sub", String.valueOf(user.userId()));
            payload.put("email", user.email());
            payload.put("name", user.name());
            payload.put("role", user.role().toApiValue());
            payload.put("iat", now);
            payload.put("exp", now + expirationSeconds);

            String headerEnc = b64Url(HEADER_JSON.getBytes(StandardCharsets.UTF_8));
            String payloadEnc = b64Url(objectMapper.writeValueAsBytes(payload));
            String signingInput = headerEnc + "." + payloadEnc;
            String signatureEnc = b64Url(hmacSha256(signingInput));
            return signingInput + "." + signatureEnc;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to generate JWT", e);
        }
    }

    public Optional<AuthUser> parseAndVerify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) {
                return Optional.empty();
            }
            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(signingInput);
            byte[] actualSig = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return Optional.empty();
            }

            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode claims = objectMapper.readTree(payloadBytes);
            long exp = claims.path("exp").asLong(0);
            if (exp <= Instant.now().getEpochSecond()) {
                return Optional.empty();
            }
            long userId = Long.parseLong(claims.path("sub").asText());
            String email = claims.path("email").asText();
            String name = claims.path("name").asText();
            Role role = Role.valueOf(claims.path("role").asText("fan").toUpperCase());
            return Optional.of(new AuthUser(userId, email, name, role));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private byte[] hmacSha256(String data) throws Exception {
        Mac mac = Mac.getInstance(HMAC_ALG);
        mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private String b64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
