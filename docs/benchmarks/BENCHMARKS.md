# FlashSeat Verified Load-Test Benchmarks

All benchmarks were measured against the real local stack (no mocks):
- **Spring Boot `4.2.1`** + **Java `25`** (virtual threads enabled)
- **PostgreSQL `17-alpine`**, **Redis `7-alpine`**, **Apache Kafka `4.4.0` (KRaft)** via Docker Compose
- **Load generator:** `grafana/k6:latest` via Docker (`--add-host=host.docker.internal:host-gateway`)
- **Hardware:** 13th Gen Intel Core i7-13650HX (14 cores / 20 threads), 23.8 GB RAM (Windows 11)
- **Date:** 2026-12-30

> **Honest note:** Backend, k6, Postgres, Redis, and Kafka all shared the same single laptop. Numbers reflect single-machine local performance with mock payment latency (`50–150ms` simulated delay on `POST /bookings/confirm`).

---

## Summary Table

| Scenario | Load Profile | Requests | Throughput | p50 | p95 | 201 / 200 | 409 Conflicts | Errors | DB Proof |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| **1. Single-Seat Collision** (`single-seat-collision.js`) | 500 VUs → 1 seat (`A1`), 1 iter each | 501 | **839.44 req/s** | 157.15 ms | 284.43 ms | `1` confirmed | `499` | `0` (0.00%) | `bookings=1, distinct=1` |
| **2. Flash-Sale Hot Drop** (`flash-sale.js`) | 500 VUs → 10 seats (`A1–A10`), 1 iter each | 510 | **1,922.06 req/s** | 11.98 ms | **26.19 ms** | `10` confirmed | `490` | `0` (0.00%) | `bookings=10, distinct=10` |
| **3. Sustained Mixed Traffic** (`sustained-mixed.js`) | 200 VUs ramping for 23s (80% `GET /seats`, 20% `POST /hold`) | **62,970** | **2,737.78 req/s** | 53.35 ms | **104.28 ms** | `50,364` reads, `50` holds | `12,555` | `1`* (0.0016%) | 0 oversells, 0 HTTP 5xx |
| **4. Idempotency Storm** (`idempotency-storm.js`) | 20 parallel checkouts, same `Idempotency-Key` | 20 | 190.66 req/s | 23.03 ms | 30.08 ms | `1` confirmed | `19` (`IN_PROGRESS`) | `0` (0.00%) | `bookings=1` |

\* Scenario 3 had **1** client-side TCP `connect: connection refused` warning from the Windows/Docker bridge during initial ramp-up (`3s` mark) out of `62,970` requests — **zero** HTTP 5xx responses from Spring Boot. Scenario 1 reflects cold JVM/connection-pool warmup as the first burst after boot.

---

## Async Pipeline Proof (Scenario 2 — After 4 Seconds)

Queried from `GET /api/v1/admin/status`:
```json
{
  "outboxPending": 0,
  "outboxPublished": 10,
  "outboxFailed": 0,
  "ticketsIssued": 10,
  "notificationsSent": 10,
  "notificationsFailed": 0,
  "dlqEventsReceived": 0
}
```

## Micrometer Counter Reconciliation (Across All 4 Runs)

Queried from `GET /actuator/metrics/{name}`:
- `flashseat.seat.hold.success` = **`62`** (`1 + 10 + 50 + 1`)
- `flashseat.seat.hold.conflict` = **`13,544`** (`499 + 490 + 12,555`)
- `flashseat.booking.confirmed` = **`12`** (`1 + 10 + 0 + 1`)
- `flashseat.outbox.published` = **`12`** (`1 + 10 + 0 + 1`)

## Artifacts
- Interactive HTML graph report: [`sustained-mixed-report.html`](./sustained-mixed-report.html) (open directly in a browser)
- Raw k6 JSON summaries:
  - `single-seat-summary.json`
  - `flash-sale-summary.json`
  - `sustained-mixed-summary.json`
  - `idempotency-storm-summary.json`
