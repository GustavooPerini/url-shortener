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
  - `write_duration` `p(95) < 500ms`
  - `redirect_active_duration`, `redirect_unknown_duration`, `redirect_expired_duration` `p(95) < 250ms`

---

## How to Reproduce

Run all commands from the repository root. No global `k6` installation is needed.

### 1. Start PostgreSQL via Docker Compose

```bash
docker compose up -d --wait postgres
```

*(Optional, for a clean database before benchmarking:)*

```bash
docker compose exec -T postgres psql -U url_shortener -d url_shortener \
  -c "TRUNCATE TABLE short_links RESTART IDENTITY; ALTER SEQUENCE short_link_seq RESTART WITH 1;"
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

This runs `grafana/k6:1.0.0` against `http://host.docker.internal:8080` using the default parameters (`VUS=20`, `WARMUP_DURATION=10s`, `DURATION=30s`, `ACTIVE_LINKS_COUNT=100`, `EXPIRED_LINKS_COUNT=20`, `UNKNOWN_LINKS_COUNT=50`).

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
- **Parameters**: `VUS=20`, `WARMUP_VUS=10`, `WARMUP_DURATION=10s`, `DURATION=30s`, `ACTIVE_LINKS_COUNT=100`, `EXPIRED_LINKS_COUNT=20`, `UNKNOWN_LINKS_COUNT=50`

### Summary Metrics (30s Sustained Load Window)

- **Sustained Throughput**: `7,948.9 req/s` (`238,466` total requests)
- **Active Redirect : Create Ratio**: `10.00:1`
- **HTTP Error Rate (`http_req_failed{phase:load}`)**: `0.000%`
- **Checks Passed (`checks{phase:load}`)**: `100.00%`
- **Thresholds**: All 6 thresholds passed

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

## Cross-Stage Comparison

| Stage | Configuration | Total Throughput | Write p50 / p95 / p99 | Read p50 / p95 / p99 | Active `302` p50 / p95 / p99 | Error Rate |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| **Stage 1** | PostgreSQL only | 7,948.9 req/s | 3.10 / 5.45 / 7.55 ms | 1.89 / 3.74 / 5.56 ms | 1.87 / 3.69 / 5.52 ms | 0.000% |
| **Stage 2** | + Redis cache-aside & negative cache | _TBD_ | _TBD_ | _TBD_ | _TBD_ | _TBD_ |
| **Stage 3** | + Async Kafka **Click** analytics | _TBD_ | _TBD_ | _TBD_ | _TBD_ | _TBD_ |
| **Stage 4** | + Rate limiting & Caffeine L1 hot-key | _TBD_ | _TBD_ | _TBD_ | _TBD_ | _TBD_ |
