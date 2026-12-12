# Load-Test Benchmarks

Repeatable Docker-based [k6](https://grafana.com/docs/k6/latest/) benchmarks measuring throughput (`req/s`) and latency (`p50` / `p95` / `p99`) across the four delivery stages described in [DESIGN.md](../DESIGN.md).

---

## Workload: Read-Heavy Baseline (`load-tests/k6/read-heavy-baseline.js`)

Exercises realistic read-heavy URL shortener traffic without requiring a global k6 installation:

- **Seeding (`setup()`)**: Seeds 100 active **Short Links** (`POST /api/v1/links`), 20 short-lived **Short Links** whose `expiresAt` is computed from the server's clock and verified as `410 Gone` before traffic starts, and a pool of 50 unknown **Short Codes** scoped to the run.
- **Warmup**: `10 VUs` for `10s` (warms JVM JIT, Tomcat threads, HikariCP pool, and PostgreSQL query plans; excluded from reported throughput and latency metrics).
- **Sustained Load**: `20 VUs` for `30s` with weighted traffic per iteration:
  - **80%** Active redirects — `GET /{shortCode}` (`redirects: 0`) → `302 Found`, verifying `Location` matches the **Destination URL** and `Cache-Control` includes `no-store`.
  - **8%** Link creations — `POST /api/v1/links` → `201 Created`, verifying a 7-character **Short Code** and echoed **Destination URL** (`10:1` active redirects to link creations).
  - **6%** Unknown **Short Code** lookups — `GET /{shortCode}` (`redirects: 0`) → `404 Not Found` with `application/problem+json`.
  - **6%** Expired **Short Link** lookups — `GET /{shortCode}` (`redirects: 0`) → `410 Gone` with `application/problem+json`.
- **Assertions & Thresholds** (evaluated on the sustained load window):
  - `http_req_failed{phase:load} < 1%` (per-endpoint `http.expectedStatuses` callbacks mark `201`, `302`, `404`, and `410` as expected for their respective requests so only unexpected statuses or network errors count as failures)
  - `checks{phase:load} > 99%`

---

## How to Reproduce

Run all commands from the repository root. No global `k6` installation is needed.

### 1. Start Backing Infrastructure via Docker Compose

```bash
# Stage 1 (PostgreSQL only)
docker compose up -d --wait postgres

# Stage 2 (PostgreSQL + Redis)
docker compose up -d --wait postgres redis

# Stage 3+ (PostgreSQL + Redis + Kafka)
docker compose up -d --wait postgres redis kafka
```

*(Optional, for a clean database and cache before benchmarking:)*

```bash
docker compose exec -T postgres psql -U url_shortener -d url_shortener \
  -c "TRUNCATE TABLE short_links RESTART IDENTITY CASCADE; ALTER SEQUENCE short_link_seq RESTART WITH 1;"
docker compose exec -T redis redis-cli FLUSHALL
```

### 2. Build and Start the Spring Boot Service

In one terminal, package and run the backend (or run `./mvnw spring-boot:run`):

```bash
cd url-shortener
./mvnw -q package -DskipTests
java -jar target/url-shortener-0.0.1-SNAPSHOT.jar
```

Wait until Tomcat is listening on port `8080`.

### 3. Run the Docker-Based k6 Load Test

In another terminal at the repository root:

```bash
docker compose --profile loadtest run --rm k6
```

This runs `grafana/k6:1.0.0` against `http://host.docker.internal:8080` using the default parameters (`VUS=20`, `WARMUP_DURATION=10s`, `DURATION=30s`, `ACTIVE_LINKS_COUNT=100`, `EXPIRED_LINKS_COUNT=20`, `UNKNOWN_CODES_COUNT=50`).

#### Common Overrides

```bash
# Quick smoke check (5 VUs, 2s warmup, 5s load)
docker compose --profile loadtest run --rm \
  -e VUS=5 -e WARMUP_DURATION=2s -e DURATION=5s \
  k6

# Longer sustained run against a custom target URL
docker compose --profile loadtest run --rm \
  -e BASE_URL=http://host.docker.internal:8080 -e VUS=40 -e DURATION=60s \
  k6
```

---

## Stage 1 Baseline — PostgreSQL Only

Recorded on **2026-12-11** against the Stage 1 service (PostgreSQL + Flyway + Spring JDBC, no Redis caching, no Kafka analytics, no rate limiting).

### Environment

- **CPU**: Intel Core Ultra 5 125H (18 logical CPUs)
- **Memory**: 14 GiB RAM
- **OS / Kernel**: Linux 7.0.0-48-generic
- **Runtime**: OpenJDK 25.0.5.1, Spring Boot 4.2.0 (`java -jar target/url-shortener-0.0.1-SNAPSHOT.jar`)
- **Database**: `postgres:17-alpine` (Docker Compose)
- **Load Generator**: `grafana/k6:1.0.0` (Docker Compose `loadtest` profile)
- **Parameters**: `VUS=20`, `WARMUP_VUS=10`, `WARMUP_DURATION=10s`, `DURATION=30s`, `ACTIVE_LINKS_COUNT=100`, `EXPIRED_LINKS_COUNT=20`, `UNKNOWN_CODES_COUNT=50`

### Summary Metrics (30s Sustained Load Window)

- **Sustained Throughput**: `7,948.9 req/s` (`238,466` total requests)
- **Active Redirect : Create Ratio**: `10.00:1`
- **HTTP Error Rate (`http_req_failed{phase:load}`)**: `0.000%`
- **Checks Passed (`checks{phase:load}`)**: `100.00%`
- **Thresholds**: All thresholds passed

| Operation | Requests | Throughput | p50 | p95 | p99 | avg | max |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **Writes (`POST /api/v1/links`)** | 19,070 | 635.7 req/s | 3.10 ms | 5.45 ms | 7.55 ms | 3.26 ms | 12.92 ms |
| **Reads (all `GET /{shortCode}`)** | 219,396 | 7,313.2 req/s | 1.89 ms | 3.74 ms | 5.56 ms | 2.05 ms | 14.26 ms |
| Active Redirect (`302 Found`) | 190,769 | 6,359.0 req/s | 1.87 ms | 3.69 ms | 5.52 ms | 2.02 ms | 14.26 ms |
| Unknown Lookup (`404 Not Found`) | 14,122 | 470.7 req/s | 2.04 ms | 3.95 ms | 5.74 ms | 2.18 ms | 10.85 ms |
| Expired Lookup (`410 Gone`) | 14,505 | 483.5 req/s | 2.07 ms | 4.04 ms | 5.79 ms | 2.24 ms | 12.86 ms |

### Baseline Observations

- Every read (`302`, `404`, and `410`) currently executes a synchronous PostgreSQL index lookup, placing sustained read p50 at `1.89 ms` and p99 at `5.56 ms` under 20 concurrent VUs.
- Link creation (`POST /api/v1/links`) is roughly `1.6x` slower at p50 (`3.10 ms` vs. `1.87 ms`) due to sequence acquisition (`short_link_seq`), unique-index insertion, and transaction commit.
- Unknown (`404`) and expired (`410`) lookups are slightly slower than active redirects (`2.04–2.07 ms` vs. `1.87 ms` p50) because they incur both the PostgreSQL query and exception-to-`ProblemDetail` JSON serialization — a direct motivation for Stage 2 negative caching in Redis.

---

## Stage 2 — Redis Cache-Aside & Negative Caching

Recorded on **2026-12-11** against the Stage 2 service (PostgreSQL + Flyway + Spring JDBC + Redis cache-aside on `GET /{shortCode}` with `min(24h, expiresAt - now)` TTL, 60s negative caching for `404`/`410`, post-commit write eviction, and PostgreSQL fallback; no Kafka analytics, no rate limiting).

### Environment

- **CPU**: Intel Core Ultra 5 125H (18 logical CPUs)
- **Memory**: 14 GiB RAM
- **OS / Kernel**: Linux 7.0.0-48-generic
- **Runtime**: OpenJDK 25.0.5.1, Spring Boot 4.2.0 (`java -jar target/url-shortener-0.0.1-SNAPSHOT.jar`)
- **Backing Services**: `postgres:17-alpine` + `redis:7-alpine` (Docker Compose)
- **Load Generator**: `grafana/k6:1.0.0` (Docker Compose `loadtest` profile)
- **Parameters**: `VUS=20`, `WARMUP_VUS=10`, `WARMUP_DURATION=10s`, `DURATION=30s`, `ACTIVE_LINKS_COUNT=100`, `EXPIRED_LINKS_COUNT=20`, `UNKNOWN_CODES_COUNT=50`

### Summary Metrics (30s Sustained Load Window)

- **Sustained Throughput**: `13,103.0 req/s` (`393,090` total requests — **+64.8%** vs. Stage 1)
- **Active Redirect : Create Ratio**: `9.97:1`
- **HTTP Error Rate (`http_req_failed{phase:load}`)**: `0.000%`
- **Checks Passed (`checks{phase:load}`)**: `100.00%`
- **Redis Cache Hit Rate (warmup + load)**: `99.96%` (`484,317` keyspace hits / `175` keyspace misses across the 170 seeded active, expired, and unknown codes)
- **Thresholds**: All thresholds passed

| Operation | Requests | Throughput | p50 | p95 | p99 | avg | max |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **Writes (`POST /api/v1/links`)** | 31,519 | 1,050.6 req/s | 2.79 ms | 4.74 ms | 6.99 ms | 2.87 ms | 50.59 ms |
| **Reads (all `GET /{shortCode}`)** | 361,571 | 12,052.4 req/s | 1.01 ms | 2.08 ms | 3.69 ms | 1.10 ms | 10.50 ms |
| Active Redirect (`302 Found`) | 314,397 | 10,479.9 req/s | 1.00 ms | 2.06 ms | 3.67 ms | 1.08 ms | 9.45 ms |
| Unknown Lookup (`404 Not Found`) | 23,746 | 791.5 req/s | 1.08 ms | 2.22 ms | 3.85 ms | 1.18 ms | 9.71 ms |
| Expired Lookup (`410 Gone`) | 23,428 | 780.9 req/s | 1.09 ms | 2.23 ms | 3.80 ms | 1.18 ms | 10.50 ms |

### Stage 2 Observations

- Serving reads from Redis cut aggregate read p50 nearly in half (`1.89 ms` → `1.01 ms`, **-46.6%**) and reduced read p95 (`3.74 ms` → `2.08 ms`, **-44.4%**) and p99 (`5.56 ms` → `3.69 ms`, **-33.6%**), lifting sustained read throughput from `7,313.2 req/s` to `12,052.4 req/s` (**+64.8%**).
- Negative caching eliminated PostgreSQL cache penetration for both `404` (`2.04 ms` → `1.08 ms` p50) and `410` (`2.07 ms` → `1.09 ms` p50) lookups, matching active redirect latency closely.
- Offloading ~12k reads/s from PostgreSQL also improved write latency (`3.10 ms` → `2.79 ms` p50, `5.45 ms` → `4.74 ms` p95) and write throughput (`635.7` → `1,050.6 req/s`) despite adding post-commit Redis eviction on `POST /api/v1/links`.

---

## Stage 3 — Async Click Analytics via Apache Kafka (KRaft)

Recorded on **2026-12-12** against the Stage 3 service (PostgreSQL + Flyway + Spring JDBC + Redis cache-aside & negative caching + asynchronous **Click** event publishing to Apache Kafka KRaft, JDBC batch-insert consumer into `clicks`, and rich `GET /api/v1/links/{shortCode}/stats` analytics; no rate limiting).

### Environment

- **CPU**: Intel Core Ultra 5 125H (18 logical CPUs)
- **Memory**: 14 GiB RAM
- **OS / Kernel**: Linux 7.0.0-48-generic
- **Runtime**: OpenJDK 25.0.5.1, Spring Boot 4.2.0 (`java -jar target/url-shortener-0.0.1-SNAPSHOT.jar`)
- **Backing Services**: `postgres:17-alpine` + `redis:7-alpine` + `apache/kafka-native:4.0.0` (Docker Compose)
- **Load Generator**: `grafana/k6:1.0.0` (Docker Compose `loadtest` profile)
- **Parameters**: `VUS=20`, `WARMUP_VUS=10`, `WARMUP_DURATION=10s`, `DURATION=30s`, `ACTIVE_LINKS_COUNT=100`, `EXPIRED_LINKS_COUNT=20`, `UNKNOWN_CODES_COUNT=50`

### Summary Metrics (30s Sustained Load Window)

- **Sustained Throughput**: `12,729.7 req/s` (`381,892` total requests — **-2.8%** vs. Stage 2, **+60.1%** vs. Stage 1)
- **Active Redirect : Create Ratio**: `10.07:1`
- **HTTP Error Rate (`http_req_failed{phase:load}`)**: `0.000%`
- **Checks Passed (`checks{phase:load}`)**: `100.00%`
- **Redis Cache Hit Rate (warmup + load)**: `99.96%` (`459,806` keyspace hits / `175` keyspace misses)
- **Async Click Ingestion Completeness (warmup + load)**: `100.00%` (`399,898 / 399,898` active redirect **Clicks** published to Kafka and batch-persisted to PostgreSQL `clicks` with zero dropped events or publish errors)
- **Thresholds**: All thresholds passed

| Operation | Requests | Throughput | p50 | p95 | p99 | avg | max |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **Writes (`POST /api/v1/links`)** | 30,342 | 1,011.4 req/s | 2.82 ms | 4.91 ms | 6.90 ms | 2.93 ms | 20.38 ms |
| **Reads (all `GET /{shortCode}`)** | 351,550 | 11,718.3 req/s | 1.03 ms | 2.15 ms | 3.49 ms | 1.14 ms | 10.77 ms |
| Active Redirect (`302 Found`) | 305,662 | 10,188.7 req/s | 1.02 ms | 2.13 ms | 3.46 ms | 1.12 ms | 10.77 ms |
| Unknown Lookup (`404 Not Found`) | 22,943 | 764.8 req/s | 1.11 ms | 2.31 ms | 3.71 ms | 1.22 ms | 8.91 ms |
| Expired Lookup (`410 Gone`) | 22,945 | 764.8 req/s | 1.10 ms | 2.28 ms | 3.67 ms | 1.21 ms | 7.45 ms |

### Stage 3 Observations

- Decoupling **Click** recording through an in-memory bounded publish queue + Apache Kafka kept active redirect latency flat despite persisting ~10k **Clicks/s** in the background: active `302` p50 moved by only `+0.02 ms` (`1.00 ms` → `1.02 ms`), p95 by `+0.07 ms` (`2.06 ms` → `2.13 ms`), and p99 stayed within noise (`3.67 ms` → `3.46 ms`).
- All `399,898` active redirects across warmup and sustained load were durably batch-inserted into PostgreSQL `clicks` (`SELECT COUNT(*) FROM clicks = 399,898`) and immediately queryable via `GET /api/v1/links/{shortCode}/stats`.
- Concurrent background JDBC batch inserts into `clicks` had negligible impact on `POST /api/v1/links` write latency (`2.79 ms` → `2.82 ms` p50, `6.99 ms` → `6.90 ms` p99), confirming that batching absorbs ~10k analytics writes/s without starving transactional writes.

---

## Cross-Stage Comparison

| Stage | Configuration | Total Throughput | Write p50 / p95 / p99 | Read p50 / p95 / p99 | Active `302` p50 / p95 / p99 | Error Rate |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| **Stage 1** | PostgreSQL only | 7,948.9 req/s | 3.10 / 5.45 / 7.55 ms | 1.89 / 3.74 / 5.56 ms | 1.87 / 3.69 / 5.52 ms | 0.000% |
| **Stage 2** | + Redis cache-aside & negative cache | 13,103.0 req/s | 2.79 / 4.74 / 6.99 ms | 1.01 / 2.08 / 3.69 ms | 1.00 / 2.06 / 3.67 ms | 0.000% |
| **Stage 3** | + Async Kafka **Click** analytics | 12,729.7 req/s | 2.82 / 4.91 / 6.90 ms | 1.03 / 2.15 / 3.49 ms | 1.02 / 2.13 / 3.46 ms | 0.000% |
| **Stage 4** | + Rate limiting & Caffeine L1 hot-key | _TBD_ | _TBD_ | _TBD_ | _TBD_ | _TBD_ |
