# FlashSeat — High-Concurrency Event Ticketing & Flash-Sale Reservation Engine

> **Goal:** Build a concurrency-safe, event-driven ticketing backend with **zero double-bookings**, atomic short-lived seat holds, persistent idempotency, **Transactional Outbox + Kafka + DLQ**, real **Testcontainers 2.x** integration tests, a minimal **React** demo UI, and verified **k6** load-test proof.
>
> **Target Timeline:** ~2–3 weeks (time-boxed; minimal UI, maximum backend rigor).
> **Folder:** `C:\Dev\booking system`
> **Suggested Resume Name:** *FlashSeat — High-Concurrency Event Ticketing & Reservation Engine* (avoid calling it a "BookMyShow Clone").

---

## 0. Pre-Flight Environment Findings (Checked on Your Machine)

Before writing a single line of code, note what is actually installed right now:

| Tool | Status | Action Needed |
| --- | --- | --- |
| **Java (`JAVA_HOME`)** | `JDK 25` (`C:\Program Files\Java\jdk-25`) — **JDK 21 is NOT installed** | **Recommended:** Use **Java 25 (LTS)** with Spring Boot 4.2.x (fully supported, virtual threads + modern JVM). Only install Eclipse Temurin 21 if you specifically want Java 21 on your resume. |
| **Maven / Gradle** | Not installed globally | Generate backend via `start.spring.io` and use the included **`mvnw.cmd`** wrapper. |
| **Docker** | CLI installed (`docker.exe`) | Confirm Docker Desktop daemon is running before Phase 1. |
| **Node / npm** | `Node v20.20.2` | Ready for React 18 + Vite + TypeScript + Tailwind. |
| **Git** | `2.55.0.windows.3` | Ready. |
| **k6** | Not installed locally | Run via Docker (`grafana/k6`) with zero install, or install later via `winget install k6`. |

### Critical Spring Boot 4.2.x Compatibility Notes
1. **Web starter:** Use `spring-boot-starter-webmvc` (Boot 4 modularized web starters).
2. **Flyway:** Must include **`spring-boot-starter-flyway`** + `flyway-database-postgresql`. Adding only `flyway-core` silently skips migrations in Boot 4.
3. **Kafka:** Use `spring-boot-starter-kafka`.
4. **Redis:** Use `spring-boot-starter-data-redis` (Lettuce + `StringRedisTemplate` + Lua script). **Drop Redisson** — simpler, zero Boot 4 lag, and shows direct Redis mastery.
5. **OpenAPI / Swagger:** Use `org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1` (Boot 4 requires **v3.x** for Jackson 3).
6. **Testcontainers 2.x:** Artifacts require the `testcontainers-` prefix:
   - `org.testcontainers:testcontainers-junit-jupiter`
   - `org.testcontainers:testcontainers-postgresql`
   - `org.testcontainers:testcontainers-kafka`
   - Package relocated: `org.testcontainers.postgresql.PostgreSQLContainer`
7. **HTTP Client:** Do not use deprecated `RestTemplate` / `TestRestTemplate` — use `RestClient` / `RestTestClient`.

---

## 1. Flaws Fixed vs. the Original Plan

| Flaw in Original Plan | Fix Baked Into This Plan |
| --- | --- |
| Calling a 5-min seat hold a "Redis distributed lock" (Redisson) | Atomic `SET seat:{eventId}:{seatId} {userId}:{holdToken} NX EX 300` **hold record** + Lua compare-and-delete release. Postgres remains the **source of truth**. |
| Relying only on Redis TTL expiration to release seats | Keep `hold_expires_at` in PostgreSQL + scheduled DB sweeper + expiry check inside conditional `UPDATE`. |
| Caching the whole seat map as one JSON blob (stale reads) | Cache **static layout/metadata** in Redis; overlay live `HELD` / `BOOKED` status on read. |
| Dual-write bug (DB commit → direct Kafka send) | **Transactional Outbox Pattern** (`outbox_events` table written inside the same DB transaction + `FOR UPDATE SKIP LOCKED` relay). |
| No consumer idempotency | `processed_events(event_id, consumer_group)` table so at-least-once Kafka delivery never creates duplicate tickets/emails. |
| Payment/network call inside DB transaction | Run mock payment call **before** opening the short `@Transactional` DB commit, with documented compensation on expired hold. |
| Unspecified "live" seat-grid update | Simple **1-second polling** (reliable, fast to build); SSE optional polish only. |
| Missing automated concurrency tests | Full **JUnit 5 + Testcontainers 2.x** suite proving zero oversells, idempotency, Lua safety, Outbox, and DLQ. |
| Auth & real payment bloat | Mock `X-User-Id` header/dropdown + configurable mock payment service (better for testing retries & DLQ). |

---

## 2. Target Architecture

```text
React 18 + TS (Vite, 1s poll)
        │
        ▼
Spring Boot 4.2.x (Java 25 / Virtual Threads)
  ├── GET /events, /seats     ──► Redis (static layout cache + hold overlay) ──► PostgreSQL
  ├── POST /seats/{id}/hold   ──► Redis SET NX EX 300 (fast 409 shield)      ──► PostgreSQL (conditional UPDATE)
  ├── DELETE /seats/{id}/hold ──► Lua compare-and-delete                     ──► PostgreSQL
  └── POST /bookings/confirm
        1. Idempotency check (DB PK + request hash)
        2. Verify hold ownership & TTL
        3. Mock Payment (outside DB row lock)
        4. Single @Transactional commit:
             • seats -> BOOKED (@Version + conditional UPDATE)
             • bookings -> INSERT (partial UNIQUE index on confirmed seat_id)
             • outbox_events -> INSERT ORDER_CONFIRMED (PENDING)
             • idempotency_keys -> SAVE response
        5. Post-commit Lua hold cleanup
        │
        ▼
Outbox Relay (@Scheduled, FOR UPDATE SKIP LOCKED)
        │
        ▼
Apache Kafka 4.4.0 (KRaft) — topic: booking.events
  ├── Group: ticket-service-group       ──► processed_events guard ──► tickets (QR hash)
  └── Group: notification-service-group ──► processed_events guard ──► notifications
        └── On failure ──► @RetryableTopic (backoff) ──► booking.events.dlt (DLQ)
```

---

## 3. Repository Layout

```text
C:\Dev\booking system\
├── backend/
│   ├── mvnw.cmd / mvnw / .mvn/
│   ├── pom.xml
│   └── src/
│       ├── main/
│       │   ├── java/com/flashseat/
│       │   │   ├── config/          # Redis, Kafka, OpenAPI, CORS, Scheduling
│       │   │   ├── controller/      # EventController, HoldController, BookingController, AdminController
│       │   │   ├── dto/             # Request/Response records (Java records)
│       │   │   ├── exception/       # GlobalExceptionHandler (ProblemDetail) + domain exceptions
│       │   │   ├── model/           # JPA entities
│       │   │   ├── repository/      # Spring Data JPA repositories
│       │   │   ├── service/         # EventService, HoldService, BookingService, MockPaymentService
│       │   │   ├── outbox/          # OutboxRelayScheduler
│       │   │   ├── messaging/       # TicketConsumer, NotificationConsumer, DltHandler
│       │   │   └── scheduler/       # HoldExpirySweeper
│       │   └── resources/
│       │       ├── application.yml
│       │       ├── lua/release_hold.lua
│       │       └── db/migration/
│       │           ├── V1__init_schema.sql
│       │           └── V2__seed_sample_event.sql
│       └── test/java/com/flashseat/
│           ├── BaseIntegrationTest.java
│           ├── ConcurrencyBookingIT.java
│           ├── HotEventTenSeatsIT.java
│           ├── IdempotencyIT.java
│           ├── HoldExpiryAndLuaSafetyIT.java
│           └── OutboxAndDlqIT.java
├── frontend/                        # React 18 + TS + Vite + Tailwind minimal demo UI
├── load-tests/
│   └── flash-sale.js                # k6 scenarios
├── docs/
│   └── benchmarks/                  # k6 output JSON + screenshots + demo GIF
├── .github/workflows/ci.yml
├── docker-compose.yml
├── .env.example
├── .gitignore
├── IMPLEMENTATION_PLAN.md
└── README.md
```

---

## 4. Phase-by-Phase Implementation Plan

> **Golden Rule:** Complete one phase, pass its **Exit Gate**, commit to Git, then move to the next phase. Do not build frontend before the backend concurrency tests are green.

### Phase 0 — Repo Setup & Spring Boot Skeleton
- Initialize Git (`git init -b main`), create `.gitignore`, `.env.example`, and top-level folders (`backend`, `frontend`, `load-tests`, `docs/benchmarks`).
- Confirm Java choice (recommended: Java 25 LTS matching installed `JDK 25`).
- Bootstrap `backend/` via `start.spring.io` (Spring Boot `4.2.1`, Maven Wrapper) with:
  - `spring-boot-starter-webmvc`
  - `spring-boot-starter-data-jpa`
  - `postgresql` driver
  - `spring-boot-starter-flyway` + `flyway-database-postgresql`
  - `spring-boot-starter-data-redis`
  - `spring-boot-starter-kafka`
  - `spring-boot-starter-validation`
  - `spring-boot-starter-actuator`
  - `org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1`
  - Test scope: `spring-boot-starter-test`, `spring-boot-testcontainers`, `testcontainers-junit-jupiter`, `testcontainers-postgresql`, `testcontainers-kafka`
- **Exit Gate:** `.\mvnw.cmd test-compile` succeeds cleanly in `backend/`. Commit: `chore: scaffold project structure and Spring Boot 4.2 backend`.

### Phase 1 — Local Infrastructure (`docker-compose.yml`)
- Configure three core services with healthchecks and persistent volumes (Postgres):
  - `postgres:17-alpine` (port `5432`, db `flashseat`)
  - `redis:7-alpine` (port `6379`)
  - `apache/kafka:4.4.0` (KRaft single-node, port `9092`, `KAFKA_AUTO_CREATE_TOPICS_ENABLE=false`)
- Add a tiny one-shot `kafka-init` container creating:
  - `booking.events` (3 partitions)
  - `booking.events.dlt` (1 partition)
  *(Let Spring Kafka `@RetryableTopic` create retry topics or pre-create cleanly.)*
- Put optional inspection UIs (e.g. Kafka UI) under Compose `--profile debug` so default startup stays fast and light.
- **Exit Gate:** `docker compose up -d` brings Postgres, Redis, and Kafka to `healthy`, and Kafka lists the created topics. Commit: `infra: add Docker Compose for Postgres, Redis, and Kafka 4.4.0`.

### Phase 2 — Database Schema & Flyway Migrations
- Write `V1__init_schema.sql`:
  - `events`: `id`, `name`, `venue`, `event_time`, `total_seats`, `created_at`
  - `seats`: `id`, `event_id` FK, `section`, `row_label`, `seat_number`, `price_cents`, `status` (`AVAILABLE | HELD | BOOKED`), `held_by_user_id`, `hold_token`, `hold_expires_at`, `version` (`BIGINT NOT NULL DEFAULT 0`), `UNIQUE(event_id, row_label, seat_number)`
  - `bookings`: `id`, `event_id` FK, `seat_id` FK, `user_id`, `amount_cents`, `status` (`CONFIRMED | CANCELLED | REFUND_PENDING`), `payment_ref`, `created_at` + **partial unique index** `UNIQUE (seat_id) WHERE status = 'CONFIRMED'`
  - `idempotency_keys`: `idempotency_key` PK, `user_id`, `request_hash`, `status` (`IN_PROGRESS | COMPLETED`), `response_status`, `response_body` JSONB, `created_at`, `expires_at`
  - `outbox_events`: `id` UUID PK, `aggregate_type`, `aggregate_id`, `event_type`, `payload` JSONB, `status` (`PENDING | PUBLISHED | FAILED`), `retry_count`, `created_at`, `published_at` + partial index on `(created_at) WHERE status = 'PENDING'`
  - `processed_events`: `(event_id, consumer_group)` composite PK, `processed_at`
  - `tickets`: `id`, `booking_id` UNIQUE FK, `qr_code_hash`, `issued_at`
  - `notifications`: `id`, `booking_id` FK, `user_id`, `channel`, `status`, `attempts`, `last_error`, `created_at`
- Write `V2__seed_sample_event.sql` (1 concert event with 50 seats; clearly documented `hot` 10-seat section for k6).
- Create matching JPA entities with `@Version` on `Seat`, set `spring.jpa.hibernate.ddl-auto=validate`.
- **Exit Gate:** Backend starts against Compose, Flyway runs `V1` and `V2`, Hibernate schema validation passes with zero warnings. Commit: `feat: add Flyway schema, seed data, and JPA entities`.

### Phase 3 — Read Path, Cache-Aside & OpenAPI
- Enable virtual threads (`spring.threads.virtual.enabled=true`).
- Implement `EventService`:
  - Cache **static** event + seat layout (`event:{eventId}:layout`, TTL 10 min) in Redis.
  - Merge **live** seat statuses (`AVAILABLE` / `HELD` / `BOOKED` + `holdExpiresAt` / `heldByUserId`) on every read so seat state is never stale.
- Endpoints:
  - `GET /api/v1/events`
  - `GET /api/v1/events/{eventId}`
  - `GET /api/v1/events/{eventId}/seats`
- Add `GlobalExceptionHandler` returning RFC 7807 `ProblemDetail` (`400`, `404`, `409`, `422`, `500`).
- Configure OpenAPI metadata (`springdoc 3.3.1`).
- **Exit Gate:** `/swagger-ui.html` works; `GET /seats` returns 50 seats accurately; Redis logs show cache miss → cache hit on static layout. Commit: `feat: implement event/seat read APIs with non-stale cache-aside and OpenAPI`.

### Phase 4 — Atomic Seat Hold Engine (Redis + Lua + DB Fallback)
- Add `src/main/resources/lua/release_hold.lua`:
  ```lua
  if redis.call("get", KEYS[1]) == ARGV[1] then
      return redis.call("del", KEYS[1])
  else
      return 0
  end
  ```
- Implement `HoldService`:
  - `POST /api/v1/events/{eventId}/seats/{seatId}/hold` (header: `X-User-Id`):
    1. Generate UUID `holdToken`.
    2. Atomic Redis `SET seat:{eventId}:{seatId} {userId}:{holdToken} NX EX 300`. If false → return `409 Conflict` immediately (Postgres shielded!).
    3. Short DB transaction: conditional `UPDATE seats SET status='HELD', held_by_user_id=:u, hold_token=:t, hold_expires_at=:exp, version=version+1 WHERE id=:id AND event_id=:e AND (status='AVAILABLE' OR (status='HELD' AND hold_expires_at < NOW()))`.
    4. If 0 rows updated → execute `release_hold.lua` immediately and return `409 Conflict`.
    5. Return `200 OK` with `{ seatId, status, holdToken, expiresAt }`.
  - `DELETE /api/v1/events/{eventId}/seats/{seatId}/hold` (headers: `X-User-Id`, `X-Hold-Token`):
    - Conditional DB reset to `AVAILABLE` (matching `userId` & `holdToken`) + `release_hold.lua`.
- Implement `HoldExpirySweeper` (`@Scheduled(fixedDelay = 15000)`):
  - Resets expired `HELD` seats in Postgres (`hold_expires_at < NOW()`) back to `AVAILABLE`.
  - Keeps inventory clean even if Redis keyspace notifications are dropped or Redis restarts.
- **Exit Gate:** Manual curl tests prove: first hold = `200`, competing hold = instant `409`, wrong token release fails, expired hold becomes `AVAILABLE` automatically. Commit: `feat: add atomic Redis seat holds, Lua release, and DB expiry sweeper`.

### Phase 5 — Checkout, Idempotency Keys, Mock Payment & Transactional Outbox
- Implement `MockPaymentService`:
  - Configurable latency (e.g. `50–150ms`) to simulate real gateway I/O **outside** the DB transaction.
  - Deterministic failure triggers (e.g. user `pay-fail` or header `X-Simulate-Payment-Failure: true`).
- Implement `BookingService.confirmBooking`:
  - `POST /api/v1/bookings/confirm` (required headers: `X-User-Id`, `Idempotency-Key`; body: `{ eventId, seatId, holdToken }`).
  - Flow:
    1. Compute SHA-256 `requestHash` from `(userId, eventId, seatId, holdToken)`.
    2. Claim/lookup `idempotency_keys` in short transaction (`INSERT ... ON CONFLICT DO NOTHING`):
       - Exists + different `requestHash` → `422 Unprocessable Entity`.
       - Exists + `COMPLETED` → replay exact stored status + JSON body immediately.
       - Exists + `IN_PROGRESS` → `409 Conflict` (retry shortly).
    3. Verify hold ownership & remaining TTL (Redis fast-check + DB read).
    4. Call `MockPaymentService.charge(...)` (**outside** DB lock). If declined → mark idempotency row completed with `402 Payment Required` and return.
    5. Final single `@Transactional` ACID commit:
       - Update `seats` → `BOOKED` (matching `status='HELD'`, `hold_token`, `hold_expires_at > NOW()`, plus `@Version`). If conflict/expired → trigger mock refund log & complete idempotency with `409`.
       - Insert `bookings` (`CONFIRMED`, `payment_ref`) — protected by partial unique index.
       - Insert `outbox_events` (`ORDER_CONFIRMED`, `PENDING`, JSON payload including `eventId`).
       - Update `idempotency_keys` → `COMPLETED` with `201` JSON payload.
    6. Post-commit best-effort `release_hold.lua`.
- Add `GET /api/v1/bookings/{bookingId}` (returns booking, ticket QR hash, and notification status).
- **Exit Gate:** Duplicate checkout with same `Idempotency-Key` returns identical `201` and creates 1 booking + 1 outbox row; tampered payload returns `422`. Commit: `feat: implement idempotent checkout, mock payment, and transactional outbox`.

### Phase 6 — Outbox Relay, Kafka Consumers, Retry Topics & DLQ
- Implement `OutboxRelayScheduler` (`@Scheduled(fixedDelay = 500)`):
  - Fetches batch (e.g. 50) of `PENDING` outbox rows with `SELECT ... FOR UPDATE SKIP LOCKED` (multi-instance safe).
  - Publishes to Kafka topic `booking.events` keyed by `bookingId`.
  - Marks `PUBLISHED` on broker ACK; increments `retry_count` on error (marks `FAILED` after max attempts).
- Configure Kafka producers/consumers (`acks=all`, `enable.idempotence=true`, manual/auto commit tuned cleanly, JSON serialization).
- Implement two independent consumer groups:
  1. `TicketConsumer` (`ticket-service-group`):
     - Checks/inserts `(eventId, "ticket-service-group")` in `processed_events` inside `@Transactional`.
     - Generates deterministic QR hash, saves `tickets` row.
  2. `NotificationConsumer` (`notification-service-group`):
     - Checks/inserts `(eventId, "notification-service-group")` in `processed_events` inside `@Transactional`.
     - If `userId == "dlq-test"`, throws a transient/simulated exception to prove `@RetryableTopic` → `booking.events.dlt`!
     - Otherwise logs & saves `SENT` row in `notifications`.
- Add `@DltHandler` logging DLQ events + `GET /api/v1/admin/status` returning outbox pending/published counts, ticket count, notification count, and DLQ count.
- **Exit Gate:**
  1. Pause Kafka (`docker compose stop kafka`), confirm a booking → succeeds with `outbox_events.status = PENDING`.
  2. Start Kafka → relay publishes automatically → ticket & notification rows appear.
  3. Book as `dlq-test` → retries execute → message lands in `booking.events.dlt`.
  Commit: `feat: add outbox relay, idempotent Kafka consumers, retries, and DLQ`.

### Phase 7 — Automated Integration Tests (Testcontainers 2.x)
- Build `BaseIntegrationTest` spinning up real Postgres 17, Redis 7, and Kafka 4.4.0 via `@ServiceConnection`.
- Write and pass all 5 core suites:
  1. `ConcurrencyBookingIT`: 50 concurrent threads racing for **1 seat** → assert **1 × `201`, 49 × `409`, 1 booking row**.
  2. `HotEventTenSeatsIT`: 100 concurrent threads racing across **10 seats** → assert **10 bookings, 0 oversells**.
  3. `IdempotencyIT`: 10 concurrent checkouts with same `Idempotency-Key` → **1 booking**, identical JSON response; reused key with different seat → `422`.
  4. `HoldExpiryAndLuaSafetyIT`: User A's hold expires → User B holds same seat → User A calls release with old token → **User B's hold stays untouched**.
  5. `OutboxAndDlqIT`: Verify `PENDING → PUBLISHED`, verify duplicate Kafka delivery produces **1 ticket only**, verify `dlq-test` lands in `booking.events.dlt`.
- **Exit Gate:** `.\mvnw.cmd verify` passes 100% green. Commit: `test: add Testcontainers 2.x concurrency, idempotency, Lua, outbox, and DLQ tests`.

### Phase 8 — Minimal Demo UI (React 18 + TypeScript + Vite + Tailwind)
- Scaffold `frontend/` with Vite (`npm create vite@latest`), React 18, TypeScript, Tailwind CSS, and Vite proxy (`/api` → `http://localhost:8080`).
- Keep UI clean and **strictly minimal**:
  - Mock user selector (`user-1`, `user-2`, `user-3`, `dlq-test`, `pay-fail`).
  - Event header + live counts (`Available`, `Held`, `Booked`).
  - Seat grid (color-coded + remaining hold countdown timer for held seats).
  - Action panel: `Hold Seat`, `Confirm & Pay` (auto `Idempotency-Key`), **`Double-Click Test`** button (fires 2 identical requests at once to demo idempotency visually!), `Release`.
  - 1-second polling (`GET /api/v1/events/{eventId}/seats`) so k6 load tests animate live in the browser.
  - Compact Bookings & Async Status table (shows ticket QR hash + notification status).
- **Exit Gate:** Two browser tabs with different mock users clearly show conflict, countdown, release, and booking confirmation live. Commit: `feat: add minimal React live seat-grid demo UI`.

### Phase 9 — k6 Load Testing, Metrics & Benchmarks
- Enable Actuator endpoints (`/actuator/health`, `/actuator/metrics`) + Micrometer counters (`seat.hold.success`, `seat.hold.conflict`, `booking.confirmed`, `outbox.published`, `dlq.routed`).
- Write `load-tests/flash-sale.js` with 2 scenarios:
  - **Hot-seat race:** `500` concurrent VUs hitting the same **10 seats** (`hold` → `confirm`).
  - **Duplicate payment storm:** `20` parallel requests reusing the same `Idempotency-Key`.
- Add a clean reset SQL/script so benchmark runs are reproducible.
- Run k6 via Docker (`grafana/k6`) or local binary; save JSON summary + console screenshot to `docs/benchmarks/`.
- Verify in Postgres: `SELECT COUNT(*) FROM bookings WHERE status = 'CONFIRMED';` → **exactly 10**.
- Record **honest, exact numbers** (CPU/RAM, VUs, RPS, p50/p95/p99, 201 count, 409 count, 5xx count = 0, oversells = 0).
- **Exit Gate:** Verified benchmark report saved in `docs/benchmarks/`. Commit: `perf: add k6 flash-sale load tests, metrics, and benchmark results`.

### Phase 10 — GitHub Polish, CI & Resume Upgrade
- Add `.github/workflows/ci.yml` running backend `mvnw verify` + frontend `npm run build`.
- Write a crisp `README.md`:
  - Short problem/solution pitch
  - Mermaid architecture diagram (Lock/Hold → Transaction + Outbox → Kafka → DLQ)
  - Verified k6 benchmark table + hardware specs
  - **Design Tradeoffs & Failure Modes** (why Redis isn't source of truth, why Outbox, why Lua, why payment is outside the DB transaction) — doubles as interview prep!
  - One-command run instructions + Swagger URL
  - Demo GIF/video of the React seat grid turning green → amber → red during k6
- Final sanity check: clean `.gitignore`, zero secrets, fresh clone runs smoothly, push to GitHub.
- Update resume: replace Project 2 with *FlashSeat* using **verified** k6 metrics + GitHub link.

---

## 5. Questions to Confirm Before Phase 0
1. **Java version:** Proceed with **Java 25** (already installed and supported by Spring Boot 4.2.x), or do you want to install **JDK 21** first?
2. **Project name:** Happy with **FlashSeat** (or another name)?
3. **k6:** Run via Docker (`grafana/k6`) so nothing extra needs installing?
4. **Docker Desktop:** Is Docker Desktop currently running on your machine?
