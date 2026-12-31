# FlashSeat

FlashSeat is a high-concurrency event ticketing and concert seat-booking backend with a clean React seat-selection interface. It is built with **Spring Boot 4.2**, **Java 25**, **PostgreSQL 17**, **Redis 7**, and **Apache Kafka 4.4**.

The project focuses on solving the real engineering problems that break ordinary booking websites when hundreds of people try to buy the same limited seats at the exact same second.

---

## The Problem

When a popular concert or sports match opens for booking, a normal CRUD application breaks in four predictable ways:

1. **Double-booking:** Two people check the same seat at the exact same moment, both see it as free, and both successfully buy it.
2. **Seats stuck forever:** A user clicks a seat, closes the tab without paying, and that seat stays locked indefinitely.
3. **Double charges on slow networks:** A buyer clicks "Pay Now" twice (or their phone retries automatically), creating duplicate bookings for the same checkout.
4. **Slow background work crashing checkout:** Tasks like generating QR tickets and sending confirmation emails take time. Running them inside the payment request slows down or crashes checkout under heavy traffic, and sending events directly to Kafka right after saving to the database risks losing those events if the app crashes in between.

## How FlashSeat Solves It

When you select a seat in FlashSeat, your request goes through a few deliberate layers designed to keep booking fast and strictly accurate:

- **Fast 5-minute seat holds:** Redis handles the first rush of clicks with an atomic claim that expires automatically after 5 minutes. If 500 people click Seat `A1` at once, 1 person wins and the other 499 are turned away instantly with `409 Conflict` before even bothering the database.
- **Database as the final safety net:** Every hold and confirmed booking is double-checked and saved inside PostgreSQL. Optimistic locking (`@Version`) and a unique rule allowing only one confirmed booking per seat make double-booking physically impossible, even if Redis restarts.
- **Safe release and cleanup:** A small Redis Lua script checks ownership before deleting a hold, so a delayed cancel request from one user can never erase someone else's newer hold. Once a seat is booked, its Redis key switches to a `BOOKED` marker so sold-out traffic continues to be blocked at Redis instead of hitting PostgreSQL. A background sweeper also clears expired holds inside PostgreSQL every 15 seconds.
- **Fresh seat availability:** Seat layout details (row, number, price) are cached in Redis for speed, while live status (`AVAILABLE`, `HELD`, `BOOKED`) is always read fresh so users never see already-sold seats pretending to be free.
- **Protection against duplicate payments:** Every hold gets an `Idempotency-Key` reused across checkout clicks and retries, paired with a SHA-256 fingerprint of the request. Retrying the same click returns the original receipt instead of charging twice, while reusing the same key for a different seat is rejected. Stale `IN_PROGRESS` keys orphaned by a crash can be reclaimed after 2 minutes, unexpected errors release the key immediately, and a scheduled job cleans up expired keys.
- **Reliable background tickets and emails:** Payment simulation runs outside the database transaction so database connections are never stuck waiting on external gateways. Once confirmed, the booking and an outbox event are saved together in one PostgreSQL transaction. A background relay pushes that event to Apache Kafka, where two separate workers generate the QR ticket and log the confirmation email. Duplicate Kafka messages are ignored safely, and repeatedly failing emails retry with backoff before moving to a Dead Letter Queue (DLQ) so nothing disappears silently.

---

## How a Booking Flows (Top to Bottom)

```mermaid
flowchart TD
    U["User (React UI or k6 Load Test)"] --> API["Spring Boot API (Java 25, Virtual Threads)"]

    API -->|"1. Browse seats<br/>(layout cached, live status fresh)"| REDIS[("Redis 7<br/>Fast Cache & 5-min Holds")]
    API -->|"2. Hold seat<br/>(atomic SET NX EX 300; Lua safe release)"| REDIS

    API -->|"3. Save hold or confirm booking<br/>(outside payment wait)"| PAY["Mock Payment Service<br/>(50-150ms simulated delay)"]
    PAY -->|"4. Approved"| DB[("PostgreSQL 17<br/>Single Source of Truth")]

    DB -->|"One ACID transaction:<br/>Seat BOOKED + Booking row +<br/>Idempotency result + Outbox PENDING"| OUTBOX["Outbox Relay<br/>(polls every 500ms)"]
    SWEEP["Hold Expiry Sweeper<br/>(every 15s)"] -->|"Clears abandoned holds"| DB

    OUTBOX -->|"5. Publishes ORDER_CONFIRMED"| KAFKA["Apache Kafka 4.4<br/>topic: booking.events"]

    KAFKA --> TC["Ticket Worker<br/>(generates QR hash)"]
    KAFKA --> NC["Notification Worker<br/>(sends/logs email)"]

    TC --> DB
    NC -->|"Success"| DB
    NC -->|"Failure: retries 3x with backoff"| DLT["Dead Letter Queue<br/>booking.events.dlt"]
    DLT -->|"Logs FAILED status"| DB
```

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| Backend | Java 25 (virtual threads), Spring Boot 4.2.1, Spring MVC, Spring Data JPA, Hibernate 7, Actuator + Micrometer |
| Database | PostgreSQL 17 (`alpine`), Flyway SQL migrations (`V1` schema, `V2` sample concert) |
| Cache & Holds | Redis 7 (`alpine`), Spring Data Redis, custom Lua script |
| Messaging | Apache Kafka 4.4.0 (KRaft mode, no ZooKeeper), Spring Kafka retries and DLQ |
| API Docs | OpenAPI 3 / Swagger UI (`springdoc-openapi` 3.2.1) |
| Frontend | React 18, TypeScript, Vite 6, Tailwind CSS 3 |
| Testing | JUnit 5 + Testcontainers 2.x (correctness), Grafana k6 (load/speed) |
| Containers & CI | Docker Compose, GitHub Actions |

---

## Repository Structure

```text
flashseat/
├── backend/                          # Spring Boot 4.2 backend (Maven Wrapper included)
│   ├── pom.xml                       # Dependencies, Spring Boot 4.2.1, integration test plugin
│   ├── mvnw / mvnw.cmd               # Runs Maven without needing a global Maven install
│   └── src/
│       ├── main/
│       │   ├── java/com/flashseat/
│       │   │   ├── config/           # Kafka topics, Lua script loader, Swagger, CORS, scheduling
│       │   │   ├── controller/       # HTTP endpoints for events, holds, bookings, and status
│       │   │   ├── dto/              # Request/response Java records and Kafka event shape
│       │   │   ├── exception/        # Clean JSON error responses (ProblemDetail)
│       │   │   ├── messaging/        # Kafka ticket worker, notification worker, and DLQ handler
│       │   │   ├── model/            # Java classes matching PostgreSQL tables
│       │   │   ├── outbox/           # Background job moving DB outbox rows into Kafka
│       │   │   ├── repository/       # Database queries and atomic updates
│       │   │   ├── scheduler/        # Sweeper resetting expired holds back to AVAILABLE
│       │   │   └── service/          # Core booking, hold, event, and mock payment logic
│       │   └── resources/
│       │       ├── application.yml   # Ports, DB/Redis/Kafka connections, and app timings
│       │       ├── db/migration/     # Versioned SQL table creation (V1) and 50-seat seed (V2)
│       │       └── lua/              # Atomic Redis hold release script (release_hold.lua)
│       └── test/
│           ├── java/com/flashseat/   # Automated integration tests (Testcontainers 2.x)
│           └── resources/            # Fast test settings (0ms mock payment delay)
├── frontend/                         # Minimal React seat-selection UI
│   └── src/
│       ├── api.ts                    # Functions that call the backend REST APIs
│       ├── types.ts                  # TypeScript types matching backend responses
│       ├── utils.ts                  # Formatting for price, date, countdown, and keys
│       └── components/               # SeatMap (live grid) and CheckoutPanel (hold/pay/receipt)
├── load-tests/                       # Grafana k6 load-testing scripts
│   ├── reset.sql                     # Resets all 50 seats back to AVAILABLE before a test
│   ├── single-seat-collision.js      # 500 users fighting for Seat A1
│   ├── flash-sale.js                 # 500 users fighting for Seats A1-A10
│   ├── sustained-mixed.js            # 200 active users browsing + holding for 23 seconds
│   └── idempotency-storm.js          # 20 duplicate checkout requests sharing one key
├── docs/
│   └── benchmarks/                   # Saved k6 JSON results, HTML graph report, and BENCHMARKS.md
├── .github/
│   └── workflows/ci.yml              # GitHub Actions CI: runs backend tests + frontend build
├── docker-compose.yml                # Starts PostgreSQL, Redis, Kafka, and creates topics
└── .env.example                      # Template for local settings (no real secrets)
```

---

## API Endpoints

Once the backend is running, you can browse and test all endpoints interactively at `http://localhost:8080/swagger-ui.html`.

- `GET /api/v1/events` — Lists all available concerts.
- `GET /api/v1/events/{eventId}` — Returns details for a single concert.
- `GET /api/v1/events/{eventId}/seats` — Returns all seats with cached layout info and live availability.
- `POST /api/v1/events/{eventId}/seats/{seatId}/hold` — Holds a seat for 5 minutes for the user in `X-User-Id`.
- `DELETE /api/v1/events/{eventId}/seats/{seatId}/hold` — Cancels a hold if `X-User-Id` and `X-Hold-Token` match.
- `POST /api/v1/bookings/confirm` — Confirms payment and books a held seat safely using `Idempotency-Key`.
- `GET /api/v1/bookings/{bookingId}` — Shows the booking receipt, generated QR ticket hash, and email status.
- `GET /api/v1/admin/status` — Returns live counts for outbox events, tickets, emails, and DLQ failures.

**Test accounts (gated behind `TEST_HOOKS_ENABLED=true`, `false` by default):** Start the backend with `TEST_HOOKS_ENABLED=true` to use `dlq-test` as `X-User-Id` (simulates email failure into the DLQ while the QR ticket still generates) or `pay-fail` / `X-Simulate-Payment-Failure: true` (simulates a declined payment, `402`).

---

## Testing and Benchmarks

FlashSeat is tested in two different ways — one checks **correctness**, and the other checks **speed under pressure**:

### 1. Correctness Tests (Testcontainers 2.x)
Run with `./mvnw verify` (or `.\mvnw.cmd verify`). Testcontainers automatically starts temporary real PostgreSQL, Redis, and Kafka containers inside Docker so every test runs against the real stack, then deletes them when done.

- **`FlashseatBackendApplicationTests`** — Confirms the app starts cleanly, migrations run, and database columns match Java entities.
- **`ConcurrencyBookingIT`** — 50 threads rush Seat `A1` at the same instant: exactly 1 succeeds, 49 get `409 Conflict`.
- **`HotEventTenSeatsIT`** — 100 threads rush Seats `A1-A10`: exactly 10 unique bookings, 0 double-bookings.
- **`IdempotencyIT`** — 10 parallel checkouts reuse one key: only 1 booking is created; reusing the key for a different seat returns `422`.
- **`HoldExpiryAndLuaSafetyIT`** — Verifies expired holds clear automatically and an old token cannot delete a new user's hold.
- **`OutboxAndDlqIT`** — Verifies outbox delivery to Kafka, duplicate messages do not create extra tickets/emails, and `dlq-test` lands in `booking.events.dlt`.
- **`PaymentFailureAndStaleKeyIT`** — Verifies declined payments (`402`) leave the seat `HELD`, stale `IN_PROGRESS` idempotency keys are reclaimed after 2 minutes, expired keys are cleaned up, and Redis keeps a `BOOKED` marker for sold-out seats.

### 2. Load and Speed Tests (Grafana k6)
Measured locally with the entire stack running on one laptop (`50-150ms` simulated payment delay on checkout):

- **Machine:** 13th Gen Intel Core i7-13650HX (14 cores / 20 threads), 23.8 GB RAM (Windows 11)
- **Date:** 2026-12-30
- **Full report:** [`docs/benchmarks/BENCHMARKS.md`](./docs/benchmarks/BENCHMARKS.md)
- **Interactive graph report:** [`docs/benchmarks/sustained-mixed-report.html`](./docs/benchmarks/sustained-mixed-report.html)

| Scenario | Seats & Users | Requests | Speed | p50 | p95 | Result | Oversells |
| --- | --- | ---: | ---: | ---: | ---: | --- | :---: |
| **Single-Seat Collision** | 1 seat (`A1`), 500 users at once | 501 | 839 req/s | 157 ms | 284 ms | 1 booked, 499 blocked (`409`) | 0 |
| **Flash-Sale Hot Drop** | 10 seats (`A1-A10`), 500 users at once | 510 | 1,922 req/s | 12 ms | 26 ms | 10 booked, 490 blocked (`409`) | 0 |
| **Sustained Mixed Traffic** | All 50 seats, 200 users for 23s (80% browse, 20% hold) | 62,970 | 2,738 req/s | 53 ms | 104 ms | 50,364 reads, 50 holds, 12,555 `409`s | 0 |
| **Idempotency Storm** | 1 held seat, 20 duplicate checkouts at once | 20 | 191 req/s | 23 ms | 30 ms | 1 booked, 19 stopped (`409`) | 0 |

*Notes: Scenario 1 was the first cold burst right after startup. In Scenario 3, 1 out of 62,970 requests hit a local Windows/Docker bridge connection refusal during ramp-up (`0.0016%`); the backend itself returned zero HTTP 5xx errors. After Scenario 2, all 10 bookings produced 10 outbox events, 10 QR tickets, and 10 sent emails with 0 DLQ errors.*

---

## Known Limitations and Design Choices

These are intentional simplifications to keep the project focused and easy to run locally:

- **No login/password or endpoint ownership checks:** Users are switched via an `X-User-Id` header or dropdown so the codebase stays focused on booking correctness rather than auth boilerplate. Because there is no auth layer, `GET /api/v1/bookings/{bookingId}` and `GET /api/v1/admin/status` are intentionally unauthenticated in this demo.
- **Simulated payments:** `MockPaymentService` mimics network delay and declined cards instead of calling a real gateway like Razorpay or Stripe.
- **1-second polling instead of WebSockets:** The React seat grid refreshes once every second. It is simple, reliable, and plenty for watching live seat holds and sales happen.
- **Single-node Kafka and local benchmarks:** The Docker setup runs one broker for local development, and k6 benchmarks ran on a single laptop sharing CPU and RAM with all containers rather than a distributed cloud cluster.
- **PostgreSQL always wins over Redis:** Even though Redis handles fast burst blocking, Redis lives in RAM and is not treated as permanent storage. Final booking rules are always enforced in PostgreSQL.

---

## Prerequisites and Setup

### Required Software
- **Docker Desktop** (runs PostgreSQL, Redis, Kafka, Testcontainers, and k6)
- **JDK 25** (Temurin or Oracle)
- **Node.js 20+** (includes `npm`)
- **Git**

*Maven and k6 do not need to be installed separately — Maven runs via the included `mvnw`/`mvnw.cmd` wrapper, and k6 runs inside Docker.*

> **Port note:** Docker PostgreSQL uses host port **`5433`** (`5433:5432`) so it does not clash with a local Windows PostgreSQL install on `5432`. Copy `.env.example` to `.env` if you want to customize ports or timings.

### 1. Start PostgreSQL, Redis, and Kafka
```bash
docker compose up -d
docker compose ps
```
Wait until `flashseat-postgres`, `flashseat-redis`, and `flashseat-kafka` show `healthy`.

### 2. Start the Backend
```bash
cd backend
# Windows
.\mvnw.cmd spring-boot:run
# macOS / Linux
./mvnw spring-boot:run
```
Flyway automatically creates all tables and seeds 1 concert with 50 seats (`A1-A10` are the Front Stage seats). Swagger UI opens at `http://localhost:8080/swagger-ui.html`.

### 3. Start the Frontend
```bash
cd frontend
npm install
npm run dev
```
Open `http://localhost:5173`. Try opening two browser tabs as `user-1` and `user-2` to watch live holds, countdown timers, conflicts, duplicate-click protection, `dlq-test`, and `pay-fail`.

### 4. Run Tests
```bash
cd backend
.\mvnw.cmd verify   # macOS / Linux: ./mvnw verify
```

### 5. Run k6 Load Tests (Optional Live Graph)
With Docker and the backend running:
```powershell
docker exec -i flashseat-postgres psql -U flashseat -d flashseat -c "TRUNCATE TABLE notifications, tickets, processed_events, outbox_events, bookings, idempotency_keys; UPDATE seats SET status='AVAILABLE', held_by_user_id=NULL, hold_token=NULL, hold_expires_at=NULL, version=0;"
docker exec flashseat-redis redis-cli FLUSHDB

docker run --rm -p 5665:5665 --add-host=host.docker.internal:host-gateway `
  -e K6_WEB_DASHBOARD=true `
  -v "${PWD}\load-tests:/scripts" `
  grafana/k6 run /scripts/sustained-mixed.js
```
Open `http://localhost:5665` while it runs to view live graphs. To browse Kafka topics visually, run `docker compose --profile debug up -d` and visit `http://localhost:8085`.

---

## License

Built for portfolio and engineering demonstration purposes.
