package com.krikbuzz.live.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private Jwt jwt = new Jwt();
    private Admin admin = new Admin();
    private Simulator simulator = new Simulator();
    private Redis redis = new Redis();
    private Ai ai = new Ai();

    public Jwt getJwt() { return jwt; }
    public void setJwt(Jwt jwt) { this.jwt = jwt; }
    public Admin getAdmin() { return admin; }
    public void setAdmin(Admin admin) { this.admin = admin; }
    public Simulator getSimulator() { return simulator; }
    public void setSimulator(Simulator simulator) { this.simulator = simulator; }
    public Redis getRedis() { return redis; }
    public void setRedis(Redis redis) { this.redis = redis; }
    public Ai getAi() { return ai; }
    public void setAi(Ai ai) { this.ai = ai; }

    public static class Jwt {
        private String secret = "";
        private long expirationSeconds = 86400;

        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
        public long getExpirationSeconds() { return expirationSeconds; }
        public void setExpirationSeconds(long expirationSeconds) { this.expirationSeconds = expirationSeconds; }
    }

    public static class Admin {
        private String email = "admin@krikbuzz.live";
        private String password = "";
        private String name = "Match Admin";

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
    }

    public static class Simulator {
        private boolean enabled = true;
        private long intervalMs = 2500;
        private String matchId = "demo";
        private int oversPerInnings = 20;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public long getIntervalMs() { return intervalMs; }
        public void setIntervalMs(long intervalMs) { this.intervalMs = intervalMs; }
        public String getMatchId() { return matchId; }
        public void setMatchId(String matchId) { this.matchId = matchId; }
        public int getOversPerInnings() { return oversPerInnings; }
        public void setOversPerInnings(int oversPerInnings) { this.oversPerInnings = oversPerInnings; }
    }

    public static class Redis {
        private boolean enabled = false;
        private String channel = "krikbuzz:events";

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getChannel() { return channel; }
        public void setChannel(String channel) { this.channel = channel; }
    }

    public static class Ai {
        private String geminiApiKey = "";
        private String geminiModel = "gemini-2.0-flash";
        private String groqApiKey = "";
        private String groqModel = "llama-3.1-8b-instant";
        private String openrouterApiKey = "";
        private String openrouterModel = "google/gemini-2.0-flash-001";
        private int timeoutMs = 4000;

        public String getGeminiApiKey() { return geminiApiKey; }
        public void setGeminiApiKey(String geminiApiKey) { this.geminiApiKey = geminiApiKey; }
        public String getGeminiModel() { return geminiModel; }
        public void setGeminiModel(String geminiModel) { this.geminiModel = geminiModel; }
        public String getGroqApiKey() { return groqApiKey; }
        public void setGroqApiKey(String groqApiKey) { this.groqApiKey = groqApiKey; }
        public String getGroqModel() { return groqModel; }
        public void setGroqModel(String groqModel) { this.groqModel = groqModel; }
        public String getOpenrouterApiKey() { return openrouterApiKey; }
        public void setOpenrouterApiKey(String openrouterApiKey) { this.openrouterApiKey = openrouterApiKey; }
        public String getOpenrouterModel() { return openrouterModel; }
        public void setOpenrouterModel(String openrouterModel) { this.openrouterModel = openrouterModel; }
        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }

        public boolean hasAnyProvider() {
            return notBlank(geminiApiKey) || notBlank(groqApiKey) || notBlank(openrouterApiKey);
        }

        private boolean notBlank(String s) {
            return s != null && !s.isBlank();
        }
    }
}
