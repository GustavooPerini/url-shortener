# URL Shortener — Design Summary

A hands-on system design implementation of a URL shortener inspired by Bitly-style architectures, designed upfront and built incrementally in measurable stages.

See [GLOSSARY.md](./GLOSSARY.md) for canonical domain terminology and [`docs/adr/`](./docs/adr/) for recorded architectural decisions:

- [ADR 0001 — PostgreSQL as Primary Store](./docs/adr/0001-postgresql-as-primary-store.md)
- [ADR 0002 — Distinct Short Links Without URL Deduplication](./docs/adr/0002-distinct-short-links-no-deduplication.md)
- [ADR 0003 — Obfuscated Sequence with 7-Character Base62 Short Codes](./docs/adr/0003-obfuscated-sequence-base62-short-codes.md)
- [ADR 0004 — Asynchronous Click Analytics via Apache Kafka](./docs/adr/0004-async-click-analytics-via-kafka.md)

---

## Stack & Runtime

- **Language & Framework**: Java 25, Spring Boot
- **Build Tool**: Maven (with Maven Wrapper `./mvnw` inside `url-shortener/`)
- **Data Access & Migrations**: Spring JDBC (`JdbcClient` / `JdbcTemplate`) + Flyway
- **API Documentation**: OpenAPI / Swagger UI (HTTP API only in v1)
- **Local Infrastructure (Docker Compose)**: PostgreSQL, Redis, Apache Kafka (single-node KRaft), and k6 (load testing)

---

## Repository Layout

This repository uses a monorepo layout so a future web frontend can live alongside the backend:

```text
/
├── DESIGN.md              # Architecture & staged roadmap
├── GLOSSARY.md            # Canonical domain vocabulary
├── docs/adr/              # Architecture Decision Records
├── docs/benchmarks.md     # k6 load-test results & reproduction guide
├── load-tests/k6/         # Docker-based k6 load-test scripts
├── compose.yaml           # Shared local infrastructure (Postgres, Redis, Kafka, k6)
└── url-shortener/         # Java 25 / Spring Boot backend (Maven project)
```

*(A future frontend application will be added as a sibling directory at the repository root.)*

---

## Domain & Core Rules

- **Canonical terms**: **Short Link**, **Short Code**, **Custom Alias**, **Destination URL**, **Click** (see [GLOSSARY.md](./GLOSSARY.md)).
- **No deduplication**: Every shorten request creates a new, distinct **Short Link** with its own **Short Code**, keeping expiration, **Click** analytics, and future v2 user ownership isolated.
- **Auto-generated Short Codes**: PostgreSQL sequence → reversible obfuscation (bijection/Feistel permutation) → fixed 7-character case-sensitive Base62 (`[a-zA-Z0-9]`, `62^7 ≈ 3.5 trillion`). On a unique-constraint collision with a previously claimed 7-character **Custom Alias**, advance the sequence and retry.
- **Custom Aliases**: Share the same `/{shortCode}` root namespace as generated **Short Codes** (case-sensitive, `[a-zA-Z0-9_-]`, length 3–64, rejecting reserved prefixes such as `/api`, `/actuator`, `/swagger-ui`, `/v3`, `favicon.ico`, `robots.txt`).
- **Redirects & Expiration**:
  - Redirects return `302 Found` with a `Location` header and `Cache-Control: no-store` so every visit hits the server for analytics and expiration enforcement.
  - Expiration is optional (`expiresAt` must be in the future when supplied; no expiry by default).
  - Expired **Short Links** return `410 Gone` via authoritative lazy checks on `expires_at` (unknown codes return `404 Not Found`).
  - Expired rows in `short_links` are retained (never hard-deleted) so **Short Codes** are permanently retired and cannot be reclaimed.
- **Validation & Abuse Prevention**:
  - Validate **Destination URLs**: `http://` or `https://` scheme only, max 2048 characters, reject self-shortening loops pointing to this service's host (no external Safe Browsing API in v1).
  - Enforce Redis-backed per-IP rate limiting returning `429 Too Many Requests` with `Retry-After`.

---

## Target Architecture

```text
                       ┌───────────────────────────┐
                       │     Client / Browser      │
                       └─────────────┬─────────────┘
                                     │
                                     ▼
                       ┌───────────────────────────┐
                       │   Spring Boot API (v1)    │
                       │  + Redis Rate Limiter     │
                       │  + Optional L1 Caffeine   │
                       └──┬──────────┬──────────┬──┘
            (Read path)   │          │          │   (Async Click event)
                          ▼          │          ▼
               ┌──────────────┐      │   ┌─────────────┐
               │ Redis Cache  │      │   │    Kafka    │
               │ (Cache-Aside │      │   │   (KRaft)   │
               │  + Neg Cache)│      │   └──────┬──────┘
               └──────┬───────┘      │          │ (Batch consumer)
          (Cache miss)│              │(Write)   ▼
                      ▼              ▼   ┌──────────────────────┐
               ┌────────────────────────────────────────────────┐
               │                  PostgreSQL                    │
               │      short_links (seq + rows)  │  clicks       │
               └────────────────────────────────────────────────┘
```

- **Read path (Caching)**:
  - Redis cache-aside on `GET /{shortCode}` with TTL `min(24h, expiresAt - now)`.
  - 60-second negative caching for `404` / `410` responses to prevent cache penetration (evicted on write if a **Custom Alias** claims a previously `404`'d code).
  - Optional in-process **Caffeine L1 hot-key cache** explored in Stage 4.
- **Analytics path**:
  - Redirects publish **Click** events (timestamp, referrer, user-agent) asynchronously to **Apache Kafka**.
  - A Kafka consumer batch-inserts **Click** rows into PostgreSQL `clicks`.
- **Resilience defaults**:
  - If Redis is unavailable, redirects fall back gracefully to PostgreSQL.
  - If Kafka is unavailable, redirects still return `302 Found` and log/meter the failed analytics publish.

---

## API Contract (v1)

All error responses use **RFC 7807 `ProblemDetail`** JSON format.

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/v1/links` | Create a **Short Link** (`destinationUrl`, optional `customAlias`, optional `expiresAt`) → `201 Created` |
| `GET` | `/{shortCode}` | Redirect to **Destination URL** (`302 Found`) or `404` / `410` |
| `GET` | `/api/v1/links/{shortCode}` | Fetch **Short Link** metadata (destination, timestamps, status) |
| `GET` | `/api/v1/links/{shortCode}/stats` | Fetch **Click** analytics (total clicks, time-series breakdown, top referrers, optional `from`/`to` range) |

**v2 scope (intentionally deferred)**: User accounts, authentication, `owner_id` / `users` tables (to be added cleanly via Flyway migrations), and authenticated `PATCH` / `DELETE` link management endpoints.

---

## 4-Stage Build & Benchmark Plan

1. **Stage 1 — Core Service (PostgreSQL + Flyway)**:
   Shortening (obfuscated 7-char Base62 + **Custom Alias** + URL validation), `302` redirect, optional expiration (`410 Gone`), metadata endpoint, Swagger UI, unit & integration tests (Testcontainers), and baseline **k6** benchmark.
2. **Stage 2 — Read-Path Caching (Redis)**:
   Redis cache-aside, expiration-aligned TTL, negative caching + write eviction, and **k6** benchmark comparing PostgreSQL-only vs. Redis-cached latency and throughput.
3. **Stage 3 — Async Click Analytics (Kafka)**:
   Async **Click** event publishing on redirect, Kafka batch consumer writing to PostgreSQL, `GET /api/v1/links/{shortCode}/stats`, and **k6** benchmark verifying redirect latency stays flat under click tracking.
4. **Stage 4 — Protection & Observability**:
   Redis-backed per-IP rate limiting (`429`), Spring Actuator + Micrometer/Prometheus metrics (cache hit ratio, p95/p99 latency, Kafka lag), and optional **Caffeine L1 hot-key cache** benchmark.
