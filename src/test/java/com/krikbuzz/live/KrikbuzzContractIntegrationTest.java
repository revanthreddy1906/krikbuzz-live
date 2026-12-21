package com.krikbuzz.live;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end API Contract Tests verifying every required route, role guard,
 * prediction lock/scoring/no-duplicate rule, chat rate limit + 422 moderation,
 * and grounded Ask the Match Q&A.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:krikbuzz_test;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "app.simulator.enabled=false",
        "app.redis.enabled=false",
        "app.admin.email=admin@test.local",
        "app.admin.password=TestAdminOnly!123"
})
class KrikbuzzContractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void fullRequiredContractFlow() throws Exception {
        // 1. Health check
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        // 2. Auth: signup creates FAN role; login works
        MvcResult signupRes = mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"fan1@test.com","password":"Password123","name":"Aarav Fan"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("fan"))
                .andReturn();
        String fanToken = objectMapper.readTree(signupRes.getResponse().getContentAsString())
                .path("token").asText();

        // Admin login
        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"admin@test.local","password":"TestAdminOnly!123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("admin"))
                .andReturn();
        String adminToken = objectMapper.readTree(adminLogin.getResponse().getContentAsString())
                .path("token").asText();

        // 3. Role enforcement: simulate requires ADMIN (401 unauth, 403 fan, 200 admin)
        mockMvc.perform(post("/api/matches/demo/simulate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/matches/demo/simulate")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());

        // 4. List matches includes `demo`
        mockMvc.perform(get("/api/matches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matches[0].id").value("demo"));

        // 5. Prediction before over 1 starts -> allowed; duplicate -> 409
        mockMvc.perform(post("/api/matches/demo/predictions")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"innings":1,"over":1,"bucket":"6-10"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.bucket").value("6-10"));

        mockMvc.perform(post("/api/matches/demo/predictions")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"innings":1,"over":1,"bucket":"11+"}
                                """))
                .andExpect(status().isConflict());

        // 6. Admin simulates 6 legal balls scoring 1, 2, 0, 4, 1, 0 = 8 runs (bucket 6-10 -> 10 pts!)
        int[] over1Runs = {1, 2, 0, 4, 1, 0};
        long lastSeq = 0;
        for (int r : over1Runs) {
            MvcResult simRes = mockMvc.perform(post("/api/matches/demo/simulate")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"runs\":" + r + "}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.type").value("ball"))
                    .andReturn();
            long seq = objectMapper.readTree(simRes.getResponse().getContentAsString()).path("seq").asLong();
            assertTrue(seq > lastSeq, "seq must strictly increase");
            lastSeq = seq;
        }

        // Prediction on started/finished over 1 now locked -> 409
        mockMvc.perform(post("/api/matches/demo/predictions")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"innings":1,"over":1,"bucket":"0-5"}
                                """))
                .andExpect(status().isConflict());

        // Leaderboard should award exact 10 points to Aarav Fan!
        mockMvc.perform(get("/api/matches/demo/leaderboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leaderboard[0].name").value("Aarav Fan"))
                .andExpect(jsonPath("$.leaderboard[0].points").value(10))
                .andExpect(jsonPath("$.leaderboard[0].exactHits").value(1));

        // 7. Replay endpoint: balls since seq 2 returns seq 3..6
        MvcResult replayRes = mockMvc.perform(get("/api/matches/demo/balls?since=2"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode replayBalls = objectMapper.readTree(replayRes.getResponse().getContentAsString()).path("balls");
        assertEquals(4, replayBalls.size());
        assertEquals(3, replayBalls.get(0).path("seq").asLong());
        assertEquals(6, replayBalls.get(3).path("seq").asLong());

        // 8. Chat moderation (422) + rate limit (429 after 5 messages in 10s)
        mockMvc.perform(post("/api/matches/demo/chat")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"text":"what a b@stard move"}
                                """))
                .andExpect(status().isUnprocessableEntity());

        // Abuse counted? Wait: 422 was after consuming 1 slot in limiter; send 4 more allowed, then 6th gets 429
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/api/matches/demo/chat")
                            .header("Authorization", "Bearer " + fanToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"text\":\"Great shot number " + i + "!\"}"))
                    .andExpect(status().isCreated());
        }
        mockMvc.perform(post("/api/matches/demo/chat")
                        .header("Authorization", "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"text":"One more message too fast!"}
                                """))
                .andExpect(status().isTooManyRequests());

        // 9. Ask the match: grounded answer + honest refusal for out-of-scope question
        MvcResult askScore = mockMvc.perform(post("/api/matches/demo/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"What is the current score?"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grounded").value(true))
                .andExpect(jsonPath("$.refused").value(false))
                .andReturn();
        String answer = objectMapper.readTree(askScore.getResponse().getContentAsString()).path("answer").asText();
        assertTrue(answer.contains("8/0"), "Expected exact score 8/0 in grounded answer: " + answer);

        mockMvc.perform(post("/api/matches/demo/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"Who won the 1983 World Cup?"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refused").value(true));
    }
}
