# 11: Optional Caffeine L1 hot-key cache and 4-stage k6 benchmark comparison

**What to build:** An optional, configurable short-TTL in-process Caffeine L1 cache layered in front of Redis to absorb viral hot-key redirect spikes, paired with a viral hot-key k6 load-test scenario and a comparative benchmark report across all four stages (PostgreSQL-only, Redis L2, Kafka async analytics, and rate-limited + L1 hot-key).

**Blocked by:** 05: Stage 1 baseline k6 load-test harness, 06: Redis cache-aside on redirects with expiration-aligned TTL, negative caching, and PostgreSQL fallback, 08: Rich Click analytics (time-series breakdown, top referrers, and time-range filters), 09: Redis-backed per-IP rate limiting (`429 Too Many Requests`), 10: Observability — Actuator health checks and Prometheus/Micrometer metrics

**Status:** ready-for-agent

- [ ] A configurable in-process Caffeine L1 cache (bounded size, short TTL, toggleable via configuration) sits in front of Redis on the `GET /{shortCode}` read path.
- [ ] L1 cache entries honor **Short Link** `expiresAt` checks against the injected `Clock` and are evicted on write when a **Short Link** is created, preventing stale expired links or shadowed **Custom Aliases**.
- [ ] Micrometer metrics expose L1 cache hits and misses alongside L2 Redis metrics.
- [ ] HTTP integration tests verify L1 hit behavior, expiration transition (`302` → `410`) via the `Clock` seam, and toggleability.
- [ ] k6 load-test suite includes a viral hot-key scenario (skewed traffic targeting a small set of **Short Links**) and documents side-by-side latency (p50/p95/p99) and throughput measurements across Stage 1 (PostgreSQL), Stage 2 (Redis L2), Stage 3 (Kafka async **Clicks**), and Stage 4 (rate limiting + Caffeine L1).
