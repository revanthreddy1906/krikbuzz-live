# Krikbuzz Live — Architecture

## 1. System Overview

Krikbuzz Live is a real-time cricket match centre built with **Java 25** and **Spring Boot 4.1.0**, serving a mobile-first, offline-capable PWA directly from the same origin as the REST API and native WebSocket hub.

```mermaid
flowchart LR
    Client["Mobile-First PWA Client\n(HTML / CSS / JS / Service Worker)"]
    LB["HTTPS / WSS Edge\n(Render / Railway / Fly.io)"]
    App1["Krikbuzz Live Instance 1\nREST + WS Hub + Ball Simulator"]
    App2["Krikbuzz Live Instance 2\nREST + WS Hub (G1 Horizontal Scale)"]
    DB[("Persistent DB\nH2 File (local) / PostgreSQL (prod)")]
    Redis[("Redis Pub/Sub\n(G1 Multi-Instance Fan-Out)")]
    LLM["Optional LLM API\n(Gemini / Groq / OpenRouter)"]

    Client -- "REST /api/**" --> LB
    Client -- "WSS /ws?matchId=demo&since=seq" --> LB
    LB --> App1
    LB --> App2
    App1 --> DB
    App2 --> DB
    App1 -- "publish ball / chat / leaderboard" --> Redis
    Redis -- "broadcast to all gateways" --> App1
    Redis -- "broadcast to all gateways" --> App2
    App1 -. "async commentary / Q&A / mod" .-> LLM
```

---

## 2. Data Model (ER Diagram)

```mermaid
erDiagram
    USERS {
        bigint id PK
        varchar email UK "unique, lowercase"
        varchar name
        varchar password_hash "PBKDF2WithHmacSHA256 + 16B salt"
        varchar role "FAN | ADMIN"
        timestamp created_at
    }

    MATCHES {
        varchar id PK "e.g. demo"
        varchar title
        varchar team_a
        varchar team_b
        int overs_per_innings
        varchar status "LIVE | COMPLETED"
        int current_round "increments on demo loop"
        int current_innings "1 | 2"
        bigint last_seq "strictly monotonic"
        boolean auto_simulate
    }

    BALLS {
        bigint id PK
        varchar match_id FK
        bigint seq "UK(match_id, seq)"
        int round_number
        int innings
        int over_number "1-indexed"
        int ball_in_over
        varchar batter
        varchar bowler
        int runs_off_bat
        int extra_runs
        varchar extra_type "WIDE | NO_BALL | BYE | LEG_BYE"
        int total_runs
        boolean is_legal "false for wide/no-ball"
        boolean is_wicket
        varchar commentary
        varchar commentary_source
    }

    PREDICTIONS {
        bigint id PK
        varchar match_id FK
        int round_number
        bigint user_id FK
        varchar user_name
        int innings
        int over_number
        varchar bucket "0-5 | 6-10 | 11+"
        boolean scored
        int actual_runs
        varchar actual_bucket
        int points "10 exact | 3 adjacent | 0"
    }

    CHAT_MESSAGES {
        bigint id PK
        varchar match_id FK
        bigint user_id FK
        varchar user_name
        varchar user_role
        varchar text
        timestamp created_at
    }

    INNINGS_SUMMARIES {
        bigint id PK
        varchar match_id FK
        int round_number
        int innings
        int total_runs
        int total_wickets
        varchar highlight_1
        varchar highlight_2
        varchar highlight_3
        varchar source
    }

    MATCHES ||--o{ BALLS : "records"
    MATCHES ||--o{ PREDICTIONS : "scores"
    MATCHES ||--o{ CHAT_MESSAGES : "hosts"
    MATCHES ||--o{ INNINGS_SUMMARIES : "summarizes"
    USERS ||--o{ PREDICTIONS : "submits"
    USERS ||--o{ CHAT_MESSAGES : "sends"
```

### Key Constraints & Indexes
- `uk_balls_match_seq` on `balls(match_id, seq)` — guarantees gap-free ordering and strict uniqueness even under concurrent simulation.
- `idx_balls_match_round_inn` on `balls(match_id, round_number, innings)` — fast scorecard recomputation.
- `uk_predictions_unique_fan_over` on `predictions(match_id, round_number, user_id, innings, over_number)` — enforces one prediction per fan per over at the database level (race-safe, returns `409 Conflict`).
- `uk_summary_match_round_inn` on `innings_summaries(match_id, round_number, innings)` — ensures one summary per innings.
- When the `demo` match loops after 2 innings end, `current_round` increments while **`seq` stays strictly monotonically increasing forever**, so clients holding `since=180` never stall on loop reset.

---

## 3. Gap-Free Reconnect Replay Flow (M3)

```mermaid
sequenceDiagram
    participant C as Fan Client (lastSeq = 12)
    participant WS as MatchWebSocketHandler
    participant DB as Database (balls)
    participant Sim as BallSimulatorService

    C->>WS: Connect /ws?matchId=demo&since=12
    WS->>WS: Register session in SYNCING state (pending queue)
    WS->>DB: SELECT * FROM balls WHERE match_id='demo' AND seq > 12 ORDER BY seq ASC
    Sim->>DB: Persist seq=15 (afterCommit broadcast)
    Sim->>WS: broadcastBall(seq=15)
    WS->>WS: Session is SYNCING -> buffer seq=15 in pending queue
    DB-->>WS: Returns [seq=13, seq=14, seq=15]
    WS->>C: Send seq=13 (lastSentSeq=13)
    WS->>C: Send seq=14 (lastSentSeq=14)
    WS->>C: Send seq=15 (lastSentSeq=15)
    WS->>WS: Drain pending queue (skip seq=15 <= lastSentSeq)
    WS->>WS: Flip session to LIVE atomically
    Sim->>WS: broadcastBall(seq=16)
    WS->>C: Send seq=16 directly (< 50ms)
```

Every delivery passes through a synchronized per-session `lastSentSeq` guard, guaranteeing **zero missed balls** and **zero duplicates**.

---

## 4. AI Grounding & Anti-Hallucination Pipeline (M6)

```mermaid
flowchart TD
    Q["Fan Question\nPOST /api/matches/{id}/ask"] --> Scope{"Out-of-scope\ntopic check?"}
    Scope -- "Yes (e.g. 1983 WC, weather)" --> Refuse["Honest Refusal\nrefused: true"]
    Scope -- "No" --> Stats["MatchStatsService\nCompute authoritative stats from DB balls"]
    Stats --> Det["Build verified deterministic answer"]
    Det --> Key{"LLM API key\nconfigured?"}
    Key -- "No" --> ReturnDet["Return verified answer\nsource: grounded-data"]
    Key -- "Yes" --> Call["Call Gemini / Groq / OpenRouter\nwith facts JSON only + REFUSE rule"]
    Call --> Verify{"allNumbersAllowed()\nEvery number in reply\nexists in facts JSON?"}
    Verify -- "Yes" --> ReturnLLM["Return LLM answer\ngrounded: true"]
    Verify -- "No / Timeout" --> ReturnDet
```

- **Commentary (M6a)** never blocks the live feed: each ball commits and broadcasts immediately with grounded live commentary; optional LLM enrichment runs on a virtual-thread executor and pushes a `{ "type": "commentary", "seq": ... }` update asynchronously.
- **Moderation (M5)** combines leetspeak/repeated-character normalization + regex abuse/slur/threat blocking with optional LLM classification, rejecting violating messages with **HTTP 422** before persistence or broadcast.

---

## 5. Key Trade-Offs & Design Decisions

| Decision | Chosen Approach | Trade-Off |
|---|---|---|
| **WebSocket protocol** | Native WebSockets (`/ws`) instead of STOMP/Socket.IO | Simpler framing, directly matches the evaluation contract, lower overhead per frame. No built-in room/heartbeat protocol, so we manage rooms & `ping`/`pong` cleanly in `MatchWebSocketHandler`. |
| **Default storage** | File-backed H2 locally, PostgreSQL profile (`postgres`) in prod | Zero-setup `mvn spring-boot:run` / single JAR demo while keeping full SQL/JPA portability to Postgres in `docker-compose.yml`. |
| **Multi-instance broadcast** | `InMemoryEventBroadcaster` default + `RedisEventBroadcaster` behind `app.redis.enabled=true` | Local development needs no Redis server, yet flipping one flag enables multi-node fan-out across 2+ containers (G1). |
| **Auth** | Custom HMAC-SHA256 JWT + PBKDF2WithHmacSHA256 (`javax.crypto`) | Zero heavy Spring Security filter-chain boilerplate, transparent server-side `fan`/`admin` checks, constant-time signature and hash comparison. |
| **Chat rate limit ordering** | Check rate limit (5/10s) before moderation check | Protects optional LLM moderation calls from spam/DoS bursts, at the cost of a blocked abusive message also consuming one rate-limit slot. |
| **Frontend bundling** | Vanilla mobile-first HTML/CSS/JS PWA served from `src/main/resources/static/` | Single-artifact deploy with no Node build server, instant cold loads, and zero CDN dependencies for offline PWA mode. |
| **AI fallback** | Grounded deterministic engine when LLM key is unset or fails | App stays 100% accurate and responsive offline or during API outages; trades stylistic variety for guaranteed zero hallucination. |

---

## 6. What Breaks First at 100,000 Concurrent Fans?

1. **Single-node WebSocket fan-out & OS limits**:
   - A single JVM holding 100k open sockets hits file-descriptor limits (`ulimit -n`), heap overhead for session buffers, and CPU spikes if JSON is re-serialized per client.
   - *Fix*: Pre-serialize each ball JSON **once** per match before fan-out; run multiple stateless WS gateway nodes behind an L7 load balancer using Redis Pub/Sub (implemented in `RedisEventBroadcaster`) or Kafka for cross-node fan-out.
2. **Reconnect storm database reads**:
   - If a mobile tower drops and 20k fans reconnect simultaneously with `?since=<seq>`, querying Postgres directly for every replay overwhelms the connection pool.
   - *Fix*: Cache the last 500 balls per match in a Redis Sorted Set (`ZRANGEBYSCORE` by `seq`), add jittered exponential reconnect backoff on the client, and serve `/api/matches` + `/leaderboard` from a 1–2s shared cache/CDN.
3. **LLM commentary / Q&A rate limits**:
   - One commentary request per ball is constant (`O(1)` per match), not per fan — so commentary scales effortlessly. Popular "Ask the match" questions should be cached by normalized question + `lastSeq`.
