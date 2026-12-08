# URL Shortener (v1)

Status: ready-for-agent

## Problem Statement

Developers studying system design often read architectural blueprints for high-throughput URL shorteners like Bitly — covering Base62 encoding, cache-aside read paths, negative caching, asynchronous event pipelines, and rate limiting — without a working, measurable application to build and benchmark those trade-offs in practice. Meanwhile, API callers need a reliable way to turn unwieldy **Destination URLs** into compact, shareable **Short Links** with optional human-readable **Custom Aliases**, expiration control, and traffic visibility without redirect latency suffering under load.

## Solution

Build a production-style HTTP API URL shortener in Java 25 and Spring Boot backed by PostgreSQL, Redis, and Apache Kafka (KRaft) via Docker Compose, delivered incrementally in four measurable stages with k6 load-test benchmarks at each stage. Callers can create **Short Links** (with auto-generated 7-character Base62 **Short Codes** or **Custom Aliases** and optional expiration), redirect visitors via low-latency cached `302 Found` responses, inspect **Short Link** metadata, and query asynchronously recorded **Click** analytics — all documented through OpenAPI/Swagger UI and designed to evolve cleanly toward authenticated user ownership in v2.

## User Stories

1. As an API caller, I want to submit a valid **Destination URL** and receive a newly created **Short Link** with an auto-generated 7-character **Short Code**, so that I can share a compact link immediately.
2. As an API caller, I want each shorten request for the same **Destination URL** to produce a distinct **Short Link** with its own **Short Code**, so that independent expirations, **Click** statistics, and future per-user ownership never interfere with each other.
3. As an API caller, I want auto-generated **Short Codes** to be non-sequential and non-enumerable, so that external observers cannot guess adjacent **Short Links** or infer total system volume.
4. As an API caller, I want to optionally provide a **Custom Alias** when creating a **Short Link**, so that I can share memorable, human-readable links under the same root URL path.
5. As an API caller, I want **Custom Aliases** to be matched case-sensitively and validated against allowed characters and length limits, so that links behave consistently with Base62 **Short Codes** and never break URL routing.
6. As an API caller, I want a clear conflict error when requesting a **Custom Alias** that is already taken (whether active or expired), so that existing or retired **Short Codes** are never hijacked.
7. As an API caller, I want attempts to claim reserved application paths (such as API, Swagger, or health endpoints) as a **Custom Alias** to be rejected, so that user links cannot shadow service routes.
8. As an API caller, I want invalid **Destination URLs** (non-HTTP/HTTPS schemes, malformed URLs, or URLs exceeding the maximum length) to be rejected with a structured validation error, so that unsafe or broken links are never stored.
9. As an API caller, I want **Destination URLs** pointing back to the shortener's own host to be rejected, so that self-shortening redirect loops are prevented.
10. As an API caller, I want to optionally set a future expiration time when creating a **Short Link**, so that temporary links stop redirecting automatically once they expire.
11. As an API caller, I want a **Short Link** created without an expiration time to remain active indefinitely, so that permanent links do not break unexpectedly.
12. As an API caller, I want a clear validation error if I provide an expiration time in the past or present, so that I cannot accidentally create an already-expired **Short Link**.
13. As a visitor, I want requesting an active **Short Code** to redirect me immediately with HTTP `302 Found` and the **Destination URL** in the `Location` header, so that I reach the intended destination with minimal delay.
14. As a visitor, I want redirect responses to discourage browser caching of the redirect target, so that link expiration is respected immediately and **Click** analytics remain accurate.
15. As a visitor, I want requesting an unknown **Short Code** to return HTTP `404 Not Found` with a structured error response, so that missing links are clearly distinguished from expired ones.
16. As a visitor, I want requesting an expired **Short Link** to return HTTP `410 Gone` immediately after its expiration time passes, so that I know the link existed previously and is no longer active.
17. As a system operator, I want expired **Short Codes** to remain permanently retired and never be reassigned, so that historical links shared externally can never be redirected to a different **Destination URL**.
18. As an API caller, I want to inspect a **Short Link**'s metadata (its **Short Code**, **Destination URL**, creation time, expiration time, and active/expired status), so that I can verify a link without triggering a redirect or **Click**.
19. As a visitor, I want redirects for active **Short Links** to be served from a Redis cache on cache hits, so that read-heavy redirect traffic achieves low latency without hitting PostgreSQL on every request.
20. As a system operator, I want cached **Short Link** entries in Redis to expire no later than the link's own expiration time (and no longer than the default cache TTL), so that the cache never serves stale expired links or retains cold entries indefinitely.
21. As a system operator, I want repeated lookups for non-existent or expired **Short Codes** to be negatively cached in Redis for a short duration, so that invalid-link floods cannot penetrate the cache and overload PostgreSQL.
22. As an API caller, I want creating a **Custom Alias** that was recently negatively cached as `404 Not Found` to evict that negative entry immediately, so that my newly created **Short Link** redirects right away.
23. As a visitor, I want redirects to keep working via PostgreSQL even if Redis is temporarily unavailable, so that cache outages do not break link redirection.
24. As a visitor, I want every successful redirect to an active **Short Link** to emit a **Click** event asynchronously without waiting for analytics persistence, so that click tracking never slows down my redirect.
25. As a visitor, I want redirects to still return `302 Found` even if Kafka is temporarily unavailable, so that analytics pipeline issues never degrade core redirection availability.
26. As a system operator, I want a background Kafka consumer to batch-insert **Click** events (capturing timestamp, HTTP referrer, and user-agent) into PostgreSQL, so that high redirect volume translates into efficient database writes.
27. As an API caller, I want to query **Click** analytics for a **Short Link** — including total **Clicks**, time-bucketed counts (hourly or daily), and top referrers, optionally filtered by a `from`/`to` time range — so that I can understand traffic patterns for that link.
28. As an API caller, I want failed requests across all endpoints to return consistent RFC 7807 `ProblemDetail` JSON responses, so that error handling is predictable and machine-readable.
29. As an API caller, I want interactive OpenAPI / Swagger UI documentation for every endpoint, so that I can explore schemas and exercise the API directly from a browser.
30. As a system operator, I want Redis-backed per-IP rate limiting that returns HTTP `429 Too Many Requests` with a `Retry-After` header when limits are exceeded, so that abusive clients cannot spam link creation or flood the service.
31. As a system operator, I want health checks and Prometheus-compatible metrics (redirect latency percentiles, cache hit/miss rates, rate-limit rejections, Kafka publish failures and consumer lag), so that I can observe system behavior under load.
32. As a system operator, I want an optional in-process Caffeine L1 hot-key cache in front of Redis in the final stage, so that viral **Short Links** can be served from application memory without overwhelming a single Redis key.
33. As a developer learning system design, I want repeatable k6 load-test scripts runnable via Docker at each of the four delivery stages, so that I can quantitatively compare latency and throughput before and after adding caching, async analytics, rate limiting, and hot-key protection.

## Implementation Decisions

### Technology Stack & Data Access

- Built with Java 25, Spring Boot, and Maven using the Maven Wrapper so no global build tool installation is required.
- Primary data store is PostgreSQL (ADR 0001), accessed through Spring JDBC (`JdbcClient` / `JdbcTemplate`) for transparent SQL control over PostgreSQL sequences, analytical `GROUP BY` queries, and high-throughput batch inserts.
- Database schema evolution is managed from day one via Flyway SQL migrations so v2 can introduce `users` and `owner_id` cleanly without speculative unused columns in v1.
- Local backing infrastructure runs in Docker Compose: PostgreSQL, Redis, Apache Kafka in single-node KRaft mode, and k6 for load testing.

### Core Modules & Interfaces

- **Short Link Management Module**: Owns validation of **Destination URLs** and **Custom Aliases**, generation of **Short Codes**, persistence of **Short Links**, metadata retrieval, and cache eviction on creation.
  - Exposes creation, lookup-for-redirect, and metadata-inspection operations behind a narrow module interface.
  - Generates **Short Codes** by drawing the next value from a PostgreSQL sequence, passing it through a deterministic reversible permutation (bijection/Feistel cipher over the `62^7` space), and encoding it as a fixed-width 7-character Base62 string (`[a-zA-Z0-9]`) (ADR 0003).
  - Never deduplicates **Destination URLs** (ADR 0002): every creation call produces a distinct **Short Link**.
  - On a unique-constraint collision between an auto-generated **Short Code** and an already-claimed 7-character **Custom Alias**, advances the sequence and retries automatically.
  - Validates **Destination URLs**: requires `http` or `https` scheme, valid host, maximum length of 2048 characters, and rejects URLs whose host matches the shortener's configured public host (preventing self-shortening loops).
  - Validates **Custom Aliases**: case-sensitive, matches `[a-zA-Z0-9_-]`, length 3 to 64 characters, and rejects reserved root path prefixes (`api`, `actuator`, `swagger-ui`, `v3`, `favicon.ico`, `robots.txt`).
  - Validates optional `expiresAt`: when provided, must be strictly in the future relative to the injected `Clock`.
- **Short Code Codec Module**: Stateless, pure mathematical module encapsulating the reversible permutation over the `62^7` keyspace and fixed-width 7-character Base62 encoding/decoding.
- **Redirect & Caching Module**: Orchestrates the read-heavy redirect path across optional L1 Caffeine hot-key cache (Stage 4), L2 Redis cache-aside (Stage 2), and PostgreSQL fallback.
  - On cache hit for an active **Short Link**, double-checks `expiresAt` against the injected `Clock` before returning `302 Found` with `Location` and `Cache-Control: no-store`.
  - On cache miss, queries PostgreSQL, determines active vs. `410 Gone` (expired) vs. `404 Not Found` (unknown), and populates Redis:
    - Active link: TTL set to `min(24 hours, expiresAt - now)` (or 24 hours if non-expiring).
    - Unknown (`404`) or expired (`410`) code: short negative cache entry (60 seconds) to prevent cache penetration.
  - On creation of a new **Short Link** (especially a **Custom Alias**), evicts any existing Redis entry for that **Short Code** so a recently negatively cached `404` does not shadow the new link.
  - If Redis throws a connectivity/timeout error, logs and meters the failure and falls back transparently to PostgreSQL.
- **Click Analytics Module**: Decouples **Click** ingestion from redirects via Apache Kafka (ADR 0004) and serves aggregate queries from PostgreSQL.
  - Redirect path publishes a lightweight **Click** event (`shortLinkId`, `shortCode`, `clickedAt`, `referrer`, `userAgent`) to a Kafka topic asynchronously; Kafka publish failures are logged and metered and never fail the `302` redirect.
  - Kafka batch listener consumes **Click** events in batches and executes JDBC batch inserts into the PostgreSQL `clicks` table.
  - Analytics query interface aggregates total **Clicks**, time-series buckets (hourly or daily), and top referrers for a **Short Link**, with optional `from` and `to` timestamp filters.
- **Rate Limiting & Observability Module (Stage 4)**:
  - Redis-backed per-IP rate limiting (sliding window or token bucket) applied to API write and/or redirect endpoints, returning HTTP `429 Too Many Requests` with `Retry-After` and RFC 7807 `ProblemDetail`.
  - Fails open (or configurable fallback) with metrics if Redis is unavailable so a cache outage does not take down redirects.
  - Exposes Spring Actuator health/metrics endpoints and Micrometer/Prometheus counters and timers (redirect latency, cache hits/misses/negative hits, Kafka publish errors, rate-limit rejections).

### Schema Design

- **`short_link_seq` (PostgreSQL sequence)**: Monotonic sequence feeding the obfuscated 7-character Base62 **Short Code** generator.
- **`short_links` table**: Primary key `id`, unique case-sensitive `short_code` (`VARCHAR(64)` with `COLLATE "C"` or binary-exact unique index), `destination_url` (`VARCHAR(2048)`), `is_custom_alias` (boolean), `created_at` (`TIMESTAMPTZ`), and nullable `expires_at` (`TIMESTAMPTZ`). Rows are never hard-deleted upon expiration so `410 Gone` and permanent **Short Code** retirement remain authoritative.
- **`clicks` table**: Primary key `id`, foreign key `short_link_id` referencing `short_links(id)`, `clicked_at` (`TIMESTAMPTZ`), nullable `referrer`, and nullable `user_agent`. Composite index on `(short_link_id, clicked_at)` supports time-range and time-bucket analytics queries.

### HTTP API Contract (v1)

All error responses use RFC 7807 `ProblemDetail` JSON (`400 Bad Request`, `404 Not Found`, `409 Conflict`, `410 Gone`, `429 Too Many Requests`). OpenAPI specification and Swagger UI are exposed for interactive exploration.

- `POST /api/v1/links`
  - Request body: `destinationUrl` (required), `customAlias` (optional), `expiresAt` (optional ISO-8601 UTC timestamp).
  - Response: `201 Created` with `shortCode`, full `shortUrl`, `destinationUrl`, `createdAt`, `expiresAt`.
  - Errors: `400` on invalid URL, self-loop, invalid alias syntax, reserved alias, or non-future `expiresAt`; `409` on already-taken (active or retired) **Custom Alias**; `429` when rate-limited.
- `GET /{shortCode}`
  - Active **Short Link**: `302 Found` with `Location: <destinationUrl>` and `Cache-Control: no-store`; asynchronously publishes a **Click** event.
  - Expired **Short Link**: `410 Gone` (`ProblemDetail`).
  - Unknown **Short Code**: `404 Not Found` (`ProblemDetail`).
- `GET /api/v1/links/{shortCode}`
  - Returns `200 OK` with **Short Link** metadata (`shortCode`, `shortUrl`, `destinationUrl`, `customAlias`, `createdAt`, `expiresAt`, `status` of `ACTIVE` or `EXPIRED`), or `404 Not Found` if unknown. Does not record a **Click**.
- `GET /api/v1/links/{shortCode}/stats`
  - Query parameters: optional `from`, `to` (ISO-8601 UTC timestamps), optional `granularity` (`HOUR` or `DAY`, defaulting to `DAY`).
  - Returns `200 OK` with `shortCode`, `totalClicks`, `clicksOverTime` (bucket timestamp + count), and `topReferrers` (referrer + count), or `404 Not Found` if the **Short Code** does not exist.

## Testing Decisions

### What Makes a Good Test

- Tests assert **external observable behavior** (HTTP status codes, `Location` and cache headers, RFC 7807 error shapes, persisted/aggregated analytics results, and failure resilience) rather than internal implementation details, SQL call counts, or private helper methods.
- Avoid mocking repositories, Redis clients, or Kafka producers in integration tests; verify behavior through real backing services so serialization, Flyway migrations, PostgreSQL uniqueness constraints, Redis TTLs, and Kafka consumer batching are exercised for real.

### Testing Seams

1. **Primary Seam — HTTP Interface with Real Infrastructure (Testcontainers)**:
   - End-to-end tests drive the Spring Boot application exclusively through its HTTP endpoints against real PostgreSQL, Redis, and Apache Kafka (KRaft) containers (added progressively per stage), running real Flyway migrations.
   - Covers link creation, validation, reserved and conflicting **Custom Aliases**, non-deduplication, `302` redirection, `404` / `410 Gone` expiration and code retirement, Redis cache-aside, expiration-aligned TTL, negative caching and write-side cache eviction, async Kafka **Click** ingestion and `/stats` aggregation (using async polling assertions such as Awaitility), rate limiting (`429`), and graceful degradation when Redis or Kafka is unreachable.
2. **Supporting Seam — Injectable `java.time.Clock`**:
   - A single controllable `Clock` bean is injected across expiration evaluation, Redis TTL calculation, **Click** timestamping, and rate-limit windows so HTTP tests can advance time instantaneously and deterministically without wall-clock sleeps.
3. **Pure Algorithmic Verification (No Extra Seam)**:
   - The stateless **Short Code** codec (reversible permutation + 7-character Base62) is verified directly with fast property/unit tests asserting bijectivity (round-trip encode/decode across edge and sample values), fixed 7-character output width, valid Base62 alphabet, and non-sequential output distribution.

### Prior Art

- This is a greenfield repository with no existing tests; the HTTP + Testcontainers + injectable `Clock` approach establishes the baseline testing standard for the codebase.

## Out of Scope

- **User accounts, authentication, and authorization**: Deferred to v2 (along with `users` / `owner_id` schema additions via Flyway).
- **Link mutation and deletion (`PATCH` / `DELETE`)**: Intentionally omitted in v1 because unauthenticated deletion would allow any caller to destroy another caller's **Short Link**; deferred to v2 alongside auth.
- **Web frontend UI**: v1 is an HTTP API only (interactive browser testing is covered by Swagger UI).
- **Destination URL deduplication**: Explicitly rejected (ADR 0002).
- **External threat/malware URL checks** (e.g., Google Safe Browsing API): Local validation only in v1.
- **Dedicated OLAP analytics warehouse** (e.g., ClickHouse, Snowflake, BigQuery): PostgreSQL stores **Clicks** in v1.
- **Bot/crawler filtering and IP geolocation enrichment** on **Clicks**: Raw referrer and user-agent capture only in v1.
- **Multi-region deployment, database sharding, or dedicated distributed Key Generation Service cluster**: Single-region local Docker Compose deployment in v1; the sequence + obfuscated Base62 design leaves a clean upgrade path to range-based KGS later.

## Further Notes

### 4-Stage Incremental Delivery & Benchmarking Plan

The system is designed upfront as specified above and intended to be implemented and benchmarked across four vertical stages:

1. **Stage 1 — Core Service (PostgreSQL + Flyway)**: Shortening (obfuscated 7-character Base62, **Custom Aliases**, URL validation), `302` redirect, optional expiration (`410 Gone`), metadata endpoint, Swagger UI, HTTP + Testcontainers tests, and a baseline k6 load test.
2. **Stage 2 — Read-Path Caching (Redis)**: Redis cache-aside, expiration-aligned TTL, negative caching with write eviction, graceful PostgreSQL fallback, and a k6 benchmark comparing PostgreSQL-only vs. Redis-cached latency and throughput.
3. **Stage 3 — Async Click Analytics (Kafka)**: Asynchronous **Click** event publishing on redirect, Kafka batch consumer persisting to PostgreSQL, `GET /api/v1/links/{shortCode}/stats`, graceful Kafka fallback, and a k6 benchmark verifying redirect latency stays flat under click tracking.
4. **Stage 4 — Protection & Observability**: Redis-backed per-IP rate limiting (`429`), Spring Actuator + Micrometer/Prometheus metrics, optional Caffeine L1 hot-key cache, and a final k6 hot-key/rate-limit benchmark.

### Local Environment Prerequisite

- Docker Engine and Docker Compose are not yet installed on this machine and will be needed to run Testcontainers, PostgreSQL, Redis, Kafka, and k6 locally.
