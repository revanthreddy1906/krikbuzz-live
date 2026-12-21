# Krikbuzz Live — Real-Time Cricket Match Centre (Java / Spring Boot)

Built for **India AI Open · Round 2** using **Java 25**, **Spring Boot 4.1.0**, **Native WebSockets**, **JPA (H2 persistent by default, PostgreSQL ready)**, **Redis Pub/Sub scaling (G1)**, and a **mobile-first offline-capable PWA** client.

See [ARCHITECTURE.md](./ARCHITECTURE.md) for system diagrams, ER data model, reconnect replay flow, AI grounding pipeline, trade-offs, and 100k-fan scaling notes.

---

## Feature Status

| ID | Feature | Status | Notes |
|---|---|---|---|
| **M1** | Auth & server-enforced roles (`fan` / `admin`) | Done | PBKDF2WithHmacSHA256 + HMAC-SHA256 JWT; signup always assigns `fan`; `/simulate` enforces `admin` (`401`/`403`) |
| **M2** | Live feed & exact scorecard data model | Done | Monotonic `seq`, unique `(match_id, seq)`, legal-ball-only overs, CRR, RRR, target, batting/bowling cards, FoW |
| **M3** | Realtime WebSocket hub + reconnect replay | Done | `/ws?matchId=<id>&since=<seq>`; verified with **50 concurrent clients < 1s** & gap-free replay test |
| **M4** | Over predictions & live leaderboard | Done | Buckets `0-5`, `6-10`, `11+`; locked on over start; DB unique constraint; **10 exact / 3 adjacent** pts |
| **M5** | Fan chat + rate limit + AI moderation | Done | Realtime WS chat, sliding window **5 msgs / 10s** (`429`), normalized + optional LLM moderation (`422`) |
| **M6** | Non-blocking AI commentary & grounded Q&A | Done | Instant broadcast + async LLM commentary; Ask the Match refuses out-of-scope & verifies every LLM number |
| **M7** | Responsive mobile UI & accessibility | Done | Mobile-first dark UI, loading/empty/error states, ARIA labels, `aria-live`, skip link, keyboard tabs |
| **G1** | Horizontal WS scaling with Redis Pub/Sub | Done | `RedisEventBroadcaster` + 2-instance `docker-compose.yml` (`:8081` & `:8082`) |
| **G2** | AI innings summary (3 highlights) | Done | Auto-generated & broadcast when each innings ends (`GET /api/matches/{id}/summary`) |
| **Bonus** | Offline PWA scorecard | Done | `manifest.json` + `sw.js` service worker + `localStorage` snapshot cache |
| **Bonus** | Wicket push notifications | Done | Browser Notification API toggle for live wicket alerts |
| **Bonus** | Voice "Ask the match" | Done | Microphone input powered by the Web Speech API (`SpeechRecognition`) |

---

## Test Logins

| Role | Email | Password | Permissions |
|---|---|---|---|
| **Fan** | `fan@krikbuzz.live` | `Fan@1234` | Predictions, live leaderboard, fan chat, Ask AI (`403` on `/simulate`) |
| **Admin** | *(via `ADMIN_EMAIL` env var)* | *(via `ADMIN_PASSWORD` env var — never committed)* | Full fan features + `POST /api/matches/{id}/simulate` & Admin UI tab |

> Admin credentials are intentionally **not** shown in the UI or committed in the repository. Set `ADMIN_EMAIL` and `ADMIN_PASSWORD` in your environment (or host dashboard) to enable the seeded admin account. You can register any new fan account via **Sign up** or `POST /api/auth/signup`.

---

## Quick Start

### 1. Local (Zero External Dependencies)
Requires **Java 25** and **Maven 3.9+**.

```bash
cp .env.example .env   # optional — sensible defaults work out of the box
mvn spring-boot:run
```

Open `http://localhost:8080`.
- The always-live `demo` match emits a delivery every **2.5 seconds**, looping seamlessly while keeping `seq` strictly increasing.

### 2. Multi-Instance Scaled Mode (Postgres + Redis — G1)
```bash
docker compose up --build
```
- Instance 1 (simulator + API + WS hub): `http://localhost:8081`
- Instance 2 (WS hub synced via Redis Pub/Sub): `http://localhost:8082`

### 3. Cloud Deployment (Live HTTPS/WSS URL)
Spring Boot + native WebSockets requires a persistent container host (**Render**, **Railway**, or **Fly.io** — not Vercel serverless functions).
- **Render**: Connect this GitHub repo as a **Web Service** using the included `Dockerfile` / `render.yaml` blueprint. Health check path: `/api/health`.
- **Railway / Fly.io**: Deploy directly from `Dockerfile`; expose port `8080` and set `JWT_SECRET` in environment variables.
- **Note**: Remember to set a strong `JWT_SECRET` (≥ 32 bytes) in the host dashboard — never commit secrets to Git.

---

## Environment Variables (`.env.example`)

See [`.env.example`](./.env.example) for the complete list (`PORT`, `JWT_SECRET`, `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `DEMO_FAN_EMAIL`, `DEMO_FAN_PASSWORD`, `GEMINI_API_KEY`, `GROQ_API_KEY`, `OPENROUTER_API_KEY`, `SIMULATOR_ENABLED`, `SIMULATOR_INTERVAL_MS`, `REDIS_ENABLED`, `REDIS_HOST`, `REDIS_PORT`).

---

## Required API Contract

| Method | Path | Auth | Description |
|---|---|---|---|
| `GET` | `/api/health` | Public | `{ "status": "ok" }` |
| `POST` | `/api/auth/signup` | Public | `{ email, password, name }` → `201` `{ token, user }` (always `fan`) |
| `POST` | `/api/auth/login` | Public | `{ email, password }` → `200` `{ token, user }` |
| `GET` | `/api/matches` | Public | `{ matches: [...] }` (includes `demo`) |
| `GET` | `/api/matches/:id/balls?since=<seq>` | Public | `{ balls: [...] }` every ball with `seq > since` ordered ASC |
| `WS` | `/ws?matchId=<id>&since=<seq>` | Public | Streams `{ "type": "ball", "seq": ... }` (missed balls first, then live) |
| `POST` | `/api/matches/:id/predictions` | Bearer | `{ innings, over, bucket }` where `bucket ∈ {"0-5","6-10","11+"}` |
| `GET` | `/api/matches/:id/leaderboard` | Public | `{ leaderboard: [...] }` |
| `POST` | `/api/matches/:id/chat` | Bearer | `{ text }` (`429` rate limit, `422` moderation block) |
| `POST` | `/api/matches/:id/ask` | Public | `{ question }` → `{ answer, grounded, refused, source, factsUsed }` |
| `POST` | `/api/matches/:id/simulate` | Admin | Optional `{ runs, wicket, extraType, extraRuns, toggleAutoSimulate }` |

---

## Testing

```bash
mvn test
```

| Test Suite | Coverage |
|---|---|
| `MatchStatsAndModerationUnitTest` | Legal-ball overs, exact run rate, bucket mapping, obfuscation-resistant moderation |
| `KrikbuzzContractIntegrationTest` | End-to-end MockMvc contract: health, signup/login, RBAC (`401`/`403`/`200`), prediction lock/score/no-duplicate, replay, chat (`422`/`429`), grounded Ask AI + refusal |
| `WebSocketReplayAndLoadTest` | **50 concurrent WebSocket clients** receiving live balls in `< 1s`, disconnect → missed ball replay → live transition with zero gaps/duplicates |

---

## AI Usage Log

| Stage | How AI Was Used | Human Verification & Guardrails |
|---|---|---|
| **Development** | Used Antigravity (Gemini) coding assistant to scaffold Spring Boot 4.1.0 boilerplate, JPA models, native WebSocket replay handler, PWA static UI, Docker/Compose files, Mermaid diagrams, and JUnit tests | Reviewed code paths, ran full unit/contract/50-client WS tests, executed live browser walkthrough, fixed live pill sync, specialist bowler pool, and pluralization bugs |
| **Runtime (M5/M6/G2)** | Optional Gemini / Groq / OpenRouter API calls for ball commentary enrichment, chat moderation, "Ask the match" phrasing, and innings summaries | Every live ball broadcasts immediately without blocking on LLM; every Q&A reply passes `allNumbersAllowed()` numeric grounding verification; out-of-scope questions are refused deterministically; works fully offline with grounded engine when no API key is configured |
