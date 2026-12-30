# FlashSeat

High-concurrency event ticketing and flash-sale reservation engine built with **Spring Boot 4.2**, **Java 25** (virtual threads), **PostgreSQL 17**, **Redis 7**, **Apache Kafka 4.4 (KRaft)**, and a **React 18** live seat-selection interface.

Designed to stay strictly correct under flash-sale spikes: zero double-bookings, temporary 5-minute seat holds with automatic expiry, persistent idempotency with SHA-256 request fingerprinting, atomic Transactional Outbox publishing to Kafka, idempotent consumers with retry topics and a Dead Letter Queue (DLQ), full Testcontainers 2.x integration coverage, and verified k6 load-test benchmarks.

---

## The Problem

When hundreds or thousands of buyers compete for the same limited seats at the exact same second (concert drops, sports finals, movie premieres), a standard CRUD backend fails in four ways:

1. **Double-booking (race conditions):** Two users check availability simultaneously, both see `AVAILABLE`, and both buy the same seat.
2. **Dead inventory:** A user selects a seat and abandons checkout, leaving that seat locked indefinitely.
3. **Duplicate charges / bookings:** Retrying or double-clicking "Pay Now" on a slow network triggers multiple bookings for the same checkout attempt.
4. **Cascading failures and lost events:** Running slow tasks (QR ticket generation, email delivery) inside the checkout request slows down or crashes checkout; publishing directly to Kafka after a DB commit risks losing events if the process crashes in between (dual-write bug).

## The Solution

| Failure Mode | How FlashSeat Solves It |
| --- | --- |
| Race conditions | Atomic Redis `SET seat:{eventId}:{seatId} {userId}:{holdToken} NX EX 300` fast-path rejects contending traffic in memory with `409 Conflict`, backed by PostgreSQL `@Version` optimistic locking and a partial unique index `UNIQUE (seat_id) WHERE status = 'CONFIRMED'`. |
| Dead inventory | Every hold expires automatically via Redis TTL (`300s`) and a scheduled PostgreSQL expiry sweeper (`15s`) so abandoned seats return to `AVAILABLE` even if Redis restarts or drops expiration events. |
| Unsafe hold release | A Redis Lua compare-and-delete script (`release_hold.lua`) deletes a hold key only if the stored `{userId}:{holdToken}` matches, preventing a late release from wiping out another user's newer hold. |
| Stale seat maps | Cache-aside caches only static seat metadata (row, number, section, price). Live status (`AVAILABLE` / `HELD` / `BOOKED`) is overlaid freshly from PostgreSQL on every read. |
| Duplicate / tampered checkouts | Atomic `INSERT ... ON CONFLICT DO NOTHING` claims `Idempotency-Key` with a SHA-256 hash of the payload. Identical retries replay the stored response (`Idempotency-Replayed: true`); mismatched payloads return `422`. |
| Slow payment locking DB | Simulated payment I/O runs outside any open database transaction so PostgreSQL row locks and Hikari connections are never held during network waits. |
| Dual-write bug | The booking row, seat transition, idempotency completion, and `outbox_events` (`PENDING`) row commit in one ACID PostgreSQL transaction. A scheduled relay publishes pending rows using `FOR UPDATE SKIP LOCKED`. |
| Duplicate Kafka delivery and poison pills | Independent consumer groups (`ticket-service-group`, `notification-service-group`) guard work with `processed_events(event_id, consumer_group)`. Failing notifications retry with exponential backoff via `@RetryableTopic` and route permanently failing messages to `booking.events.dlt`. |

---

## Architecture

```mermaid
flowchart LR
    UI["React 18 + Vite UI<br/>(1s live polling)"] --> API["Spring Boot 4.2 API<br/>(Java 25, Virtual Threads)"]
    K6["k6 Load Tests<br/>(500 VUs / 200 VUs)"] --> API

    API -->|"Static layout cache<br/>+ atomic SET NX EX 300<br/>+ Lua release"| REDIS[("Redis 7")]
    API -->|"ACID tx: Seat @Version,<br/>Booking partial unique,<br/>Idempotency + Outbox"| PG[("PostgreSQL 17")]

    SWEEP["HoldExpirySweeper<br/>(@Scheduled 15s)"] -->|"Reset expired HELD"| PG
    RELAY["OutboxRelayScheduler<br/>(@Scheduled 500ms,<br/>FOR UPDATE SKIP LOCKED)"] -->|"Poll PENDING"| PG
    RELAY -->|"Publish keyed by bookingId"| KAFKA["Apache Kafka 4.4<br/>topic: booking.events"]

    KAFKA --> TC["TicketConsumer<br/>(ticket-service-group)"]
    KAFKA --> NC["NotificationConsumer<br/>(notification-service-group)"]

    TC -->|"processed_events guard<br/>+ QR SHA-256 hash"| PG
    NC -->|"processed_events guard<br/>+ EMAIL log"| PG
    NC -->|"3 attempts, backoff"| RETRY["Retry Topics<br/>(-retry-1000, -retry-2000)"]
    RETRY -->|"Exhausted"| DLT["Dead Letter Queue<br/>booking.events.dlt"]
    DLT --> DltHandler["@DltHandler<br/>records FAILED status"]
    DltHandler --> PG
```

### Hold and Checkout Flow

```mermaid
sequenceDiagram
    actor User
    participant API as Spring Boot API
    participant Redis as Redis 7
    participant PG as PostgreSQL 17
    participant Pay as Mock Payment
    participant Kafka as Kafka 4.4

    User->>API: POST /seats/{id}/hold (X-User-Id)
    API->>Redis: SET seat:{event}:{seat} user:token NX EX 300
    alt Already held
        Redis-->>API: nil
        API-->>User: 409 Conflict
    else Claimed
        Redis-->>API: OK
        API->>PG: Conditional UPDATE seats -> HELD
        API-->>User: 200 OK (holdToken, expiresAt)
    end

    User->>API: POST /bookings/confirm (Idempotency-Key)
    API->>PG: Atomic claim key + SHA-256 request_hash
    API->>PG: Verify hold ownership and expiry
    API->>Pay: Charge (outside DB transaction)
    Pay-->>API: Approved (paymentRef)
    API->>PG: Single ACID tx: BOOKED (@Version) + booking + outbox PENDING + idempotency COMPLETED
    API->>Redis: Lua compare-and-delete hold key
    API-->>User: 201 Created

    Note over PG,Kafka: Async outbox relay publishes ORDER_CONFIRMED to booking.events
    PG-->>Kafka: OutboxRelayScheduler -> PUBLISHED
    Kafka-->>PG: TicketConsumer -> tickets (QR hash), NotificationConsumer -> notifications (SENT/FAILED)
```

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| Backend | Java 25 (virtual threads enabled), Spring Boot 4.2.1, Spring MVC, Spring Data JPA (Hibernate 7), Spring Validation, Spring Actuator + Micrometer |
| Database | PostgreSQL 17 (`alpine`), Flyway migrations (`V1` schema, `V2` seed data) |
| Cache & Holds | Redis 7 (`alpine`), Spring Data Redis (`StringRedisTemplate`), custom Lua script |
| Messaging | Apache Kafka 4.4.0 (KRaft mode, no ZooKeeper), Spring Kafka (`@RetryableTopic`, `@DltHandler`) |
| API Docs | OpenAPI 3 / Swagger UI (`springdoc-openapi-starter-webmvc-ui` 3.2.1) |
| Frontend | React 18, TypeScript, Vite 6, Tailwind CSS 3 |
| Testing | JUnit 5, Testcontainers 2.x (`postgres:17-alpine`, `redis:7-alpine`, `apache/kafka:4.4.0`), Maven Failsafe |
| Load Testing | Grafana k6 (Docker `grafana/k6`), built-in web dashboard and HTML report export |
| CI & Containers | Docker Compose, GitHub Actions (`ci.yml`) |

---

## Repository Structure

```text
flashseat/
├── backend/                          # Spring Boot 4.2 backend (Maven Wrapper included)
│   ├── pom.xml                       # Dependencies, Spring Boot 4.2.1, Failsafe IT plugin
│   ├── mvnw / mvnw.cmd               # Maven Wrapper (no global Maven install required)
│   └── src/
│       ├── main/
│       │   ├── java/com/flashseat/
│       │   │   ├── config/           # Kafka topics, Redis Lua script bean, OpenAPI, CORS, Scheduling
│       │   │   ├── controller/       # REST endpoints (Events, Seat Holds, Bookings, Admin status)
│       │   │   ├── dto/              # Java record request/response schemas and Kafka event payload
│       │   │   ├── exception/        # Domain exceptions and RFC 7807 ProblemDetail handler
│       │   │   ├── messaging/        # Idempotent Kafka consumers, retry topics, and DLT handler
│       │   │   ├── model/            # JPA entities and enums mapped to Flyway tables
│       │   │   ├── outbox/           # OutboxRelayScheduler (FOR UPDATE SKIP LOCKED)
│       │   │   ├── repository/       # Spring Data JPA repositories and atomic native queries
│       │   │   ├── scheduler/        # HoldExpirySweeper (cleans abandoned DB holds every 15s)
│       │   │   └── service/          # EventService, HoldService, BookingService, MockPaymentService
│       │   └── resources/
│       │       ├── application.yml   # Datasource, Redis, Kafka, Actuator, and domain settings
│       │       ├── db/migration/     # Versioned Flyway SQL schema (V1) and concert seed data (V2)
│       │       └── lua/              # Atomic Redis compare-and-delete script (release_hold.lua)
│       └── test/
│           ├── java/com/flashseat/   # BaseIntegrationTest, Testcontainers config, and 5 *IT suites
│           └── resources/            # Test profile config (0ms mock payment for tight concurrency races)
├── frontend/                         # Minimal React 18 + TypeScript + Vite + Tailwind seat-grid UI
│   └── src/
│       ├── api.ts                    # Typed HTTP client matching backend REST and ProblemDetail APIs
│       ├── types.ts                  # TypeScript interfaces mirroring backend DTO records
│       ├── utils.ts                  # Price, date, countdown, and Idempotency-Key helpers
│       └── components/               # SeatMap (curved stage + live grid) and CheckoutPanel (receipt)
├── load-tests/                       # Reproducible Grafana k6 scripts and SQL reset helper
│   ├── reset.sql                     # Truncates transactional tables and resets all 50 seats
│   ├── single-seat-collision.js      # 500 VUs racing for 1 seat (A1)
│   ├── flash-sale.js                 # 500 VUs racing for 10 hot seats (A1-A10)
│   ├── sustained-mixed.js            # 200 VUs for 23s (80% GET /seats, 20% POST /hold)
│   └── idempotency-storm.js          # 20 parallel checkouts sharing one Idempotency-Key
├── docs/
│   └── benchmarks/                   # Saved k6 JSON summaries, HTML graph report, and BENCHMARKS.md
├── .github/
│   └── workflows/ci.yml              # GitHub Actions CI: backend verify + frontend production build
├── docker-compose.yml                # One-command Postgres 17, Redis 7, Kafka 4.4, and topic init
└── .env.example                      # Template for local environment overrides (no secrets)
```

---

## API Reference

Interactive OpenAPI documentation is available at `http://localhost:8080/swagger-ui.html` when the backend is running.

| Method & Path | Headers | Purpose |
| --- | --- | --- |
| `GET /api/v1/events` | - | List events |
| `GET /api/v1/events/{eventId}` | - | Get event metadata |
| `GET /api/v1/events/{eventId}/seats` | - | Get seat map (static layout cached in Redis, live status from PostgreSQL) |
| `POST /api/v1/events/{eventId}/seats/{seatId}/hold` | `X-User-Id` | Acquire a 5-minute seat hold (`200` with `holdToken`, or `409 Conflict`) |
| `DELETE /api/v1/events/{eventId}/seats/{seatId}/hold` | `X-User-Id`, `X-Hold-Token` | Safely release an owned hold via Lua compare-and-delete (`204` or `409`) |
| `POST /api/v1/bookings/confirm` | `X-User-Id`, `Idempotency-Key` | Confirm a held seat (`201`, replay `201` with `Idempotency-Replayed: true`, `402`, `409`, or `422`) |
| `GET /api/v1/bookings/{bookingId}` | - | Fetch booking receipt plus async QR ticket and notification status |
| `GET /api/v1/admin/status` | - | Outbox (`PENDING`/`PUBLISHED`/`FAILED`), tickets, notifications, and DLQ counts |
| `GET /actuator/metrics/{name}` | - | Micrometer counters (`flashseat.seat.hold.*`, `flashseat.booking.*`, `flashseat.outbox.*`, `flashseat.dlq.routed`) |

**Deterministic demo accounts:** Use `dlq-test` as `X-User-Id` to trigger notification retries through to `booking.events.dlt` (while ticket issuance still succeeds). Use `pay-fail` (or header `X-Simulate-Payment-Failure: true`) to trigger a `402 Payment Required` decline.

---

## Verification and Benchmarks

### 1. Automated Integration Tests (Testcontainers 2.x)

Run with `./mvnw verify` (or `.\mvnw.cmd verify` on Windows). Spins up real temporary `postgres:17-alpine`, `redis:7-alpine`, and `apache/kafka:4.4.0` containers and verifies the full HTTP-to-Kafka stack:

| Suite | Result | What It Verifies |
| --- | :---: | --- |
| `FlashseatBackendApplicationTests` | Pass (1/1) | Spring Boot 4.2 context, Flyway migrations, Hibernate `ddl-auto: validate` |
| `ConcurrencyBookingIT` | Pass (1/1) | 50 virtual threads racing for 1 seat (`A1`): 1 x `201`, 49 x `409`, 1 DB row |
| `HotEventTenSeatsIT` | Pass (1/1) | 100 virtual threads racing for 10 seats (`A1-A10`): 10 distinct confirmed bookings, 0 oversells |
| `IdempotencyIT` | Pass (1/1) | 10 parallel checkouts sharing one `Idempotency-Key`: 1 booking, replay returns `201` (`replayed=true`), tampered seat returns `422` |
| `HoldExpiryAndLuaSafetyIT` | Pass (1/1) | Expiry sweeper resets abandoned hold; stale token gets `409`; Lua refuses to delete new owner's Redis key |
| `OutboxAndDlqIT` | Pass (1/1) | Outbox moves `PENDING -> PUBLISHED`; duplicate Kafka delivery produces 1 ticket and 1 email; `dlq-test` retries 3x into `booking.events.dlt` |

### 2. k6 Load-Test Results

Measured locally on a single machine running backend, k6, PostgreSQL, Redis, and Kafka together (no mocks; `50-150ms` simulated payment latency on checkout).

- **Hardware:** 13th Gen Intel Core i7-13650HX (14 cores / 20 threads), 23.8 GB RAM (Windows 11)
- **Date:** 2026-12-30
- **Full report and raw JSON:** [`docs/benchmarks/BENCHMARKS.md`](./docs/benchmarks/BENCHMARKS.md)
- **Interactive graph report:** [`docs/benchmarks/sustained-mixed-report.html`](./docs/benchmarks/sustained-mixed-report.html)

| Scenario | Load Profile | Total Requests | Throughput | p50 | p95 | Outcome | Oversells |
| --- | --- | ---: | ---: | ---: | ---: | --- | :---: |
| **1. Single-Seat Collision** | 500 VUs on 1 seat (`A1`) | 501 | **839.44 req/s** | 157.15 ms | 284.43 ms | 1 x `201`, 499 x `409`, 0 errors | 0 |
| **2. Flash-Sale Hot Drop** | 500 VUs on 10 seats (`A1-A10`) | 510 | **1,922.06 req/s** | 11.98 ms | **26.19 ms** | 10 x `201`, 490 x `409`, 0 errors | 0 |
| **3. Sustained Mixed Traffic** | 200 VUs for 23s (80% `GET /seats`, 20% `POST /hold`) | **62,970** | **2,737.78 req/s** | 53.35 ms | **104.28 ms** | 50,364 reads, 50 holds, 12,555 x `409` | 0 |
| **4. Idempotency Storm** | 20 parallel checkouts, same `Idempotency-Key` | 20 | 190.66 req/s | 23.03 ms | 30.08 ms | 1 x `201`, 19 x `409`, 0 errors | 0 |

Notes:
- Scenario 1 was the cold first burst immediately after JVM startup.
- Scenario 3 logged **1** client-side TCP `connect: connection refused` warning from the Windows/Docker bridge during initial ramp-up out of `62,970` requests (`0.0016%`); Spring Boot returned **0** HTTP 5xx responses.
- After Scenario 2 (4s later), `GET /api/v1/admin/status` confirmed: `outboxPending=0`, `outboxPublished=10`, `ticketsIssued=10`, `notificationsSent=10`, `dlqEventsReceived=0`.
- Micrometer counters reconciled across all 4 runs: `hold.success=62` (`1+10+50+1`), `hold.conflict=13,544` (`499+490+12,555`), `booking.confirmed=12` (`1+10+1`), `outbox.published=12`.

---

## Design Tradeoffs

- **PostgreSQL over Redis as source of truth:** Redis absorbs burst contention and shields the connection pool, but RAM state is volatile and lock leases can expire during GC pauses. Every state transition is ultimately validated and persisted in PostgreSQL (`@Version` + partial unique index).
- **Lua script instead of Redisson `RLock`:** A 5-minute seat hold is application state with a TTL, not a long-held mutex lock. Plain `SET NX EX` plus a 5-line compare-and-delete Lua script avoids extra dependency friction and keeps behavior explicit.
- **Polling (`1s`) over WebSockets:** Keeps the demo client simple and stateless behind standard HTTP while animating live flash-sale updates cleanly.
- **Payment outside the DB transaction:** External payment latency (`50-150ms` simulated, often seconds in production) must never hold open database row locks or exhaust the connection pool. If a hold expires mid-payment, the service triggers a compensating refund log and returns `409`.
- **Single-node Kafka & mock auth:** Auth is represented via `X-User-Id` and payments via `MockPaymentService` so the repository stays focused on concurrency, consistency, and fault-tolerant messaging.

---

## Prerequisites and Local Setup

### What to Download
- **Docker Desktop** (required for Postgres, Redis, Kafka, Testcontainers, and k6)
- **JDK 25** (Eclipse Temurin or Oracle JDK 25)
- **Node.js 20+** (includes `npm`)
- **Git**

*(Maven and k6 do **not** need manual installation — the repo includes the Maven Wrapper `mvnw`/`mvnw.cmd`, and k6 runs via `grafana/k6` in Docker.)*

> **Port note:** Docker PostgreSQL maps to host port **`5433`** by default (`5433:5432`) to avoid conflicting with an existing local Windows PostgreSQL installation on `5432`. Override any port or setting by copying `.env.example` to `.env`.

### 1. Start Infrastructure
```bash
docker compose up -d
docker compose ps
```
Wait until `flashseat-postgres`, `flashseat-redis`, and `flashseat-kafka` report `healthy`. (`flashseat-kafka-init` creates `booking.events` and `booking.events.dlt` and exits with code `0`.)

### 2. Start Backend API
```bash
cd backend
# Windows
.\mvnw.cmd spring-boot:run
# macOS / Linux
./mvnw spring-boot:run
```
Flyway automatically runs `V1__init_schema.sql` and `V2__seed_sample_event.sql` (1 concert, 50 seats; Row `A` seats `A1-A10` are the Front Stage flash-sale seats).
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- Health check: `http://localhost:8080/actuator/health`

### 3. Start Frontend Demo UI
```bash
cd frontend
npm install
npm run dev
```
Open `http://localhost:5173`. Open two tabs with different accounts (`user-1`, `user-2`) to test live holds, countdown timers, conflicts, `Simulate double-click`, `dlq-test`, and `pay-fail`.

### 4. Run Automated Integration Tests
```bash
cd backend
.\mvnw.cmd verify   # macOS / Linux: ./mvnw verify
```

### 5. Reproduce k6 Benchmarks (Optional Live Dashboard)
With Docker and the backend running, reset state and run any script under `load-tests/`:

```powershell
# Reset database and Redis
docker exec -i flashseat-postgres psql -U flashseat -d flashseat -c "TRUNCATE TABLE notifications, tickets, processed_events, outbox_events, bookings, idempotency_keys; UPDATE seats SET status='AVAILABLE', held_by_user_id=NULL, hold_token=NULL, hold_expires_at=NULL, version=0;"
docker exec flashseat-redis redis-cli FLUSHDB

# Run sustained mixed test with live browser dashboard at http://localhost:5665
docker run --rm -p 5665:5665 --add-host=host.docker.internal:host-gateway `
  -e K6_WEB_DASHBOARD=true `
  -v "${PWD}\load-tests:/scripts" `
  grafana/k6 run /scripts/sustained-mixed.js
```

To inspect Kafka topics visually, start the optional debug UI:
```bash
docker compose --profile debug up -d
```
Then open `http://localhost:8085`.

---

## License

Built for portfolio and engineering demonstration purposes.
