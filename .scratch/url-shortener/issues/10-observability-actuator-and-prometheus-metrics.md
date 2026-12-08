# 10: Observability — Actuator health checks and Prometheus/Micrometer metrics

**What to build:** Production-style health and metrics instrumentation via Spring Actuator and Micrometer/Prometheus so operators can verify service liveness/readiness and observe redirect latency percentiles, Redis cache effectiveness, Kafka publish failures, and rate-limit rejections under load.

**Blocked by:** 06: Redis cache-aside on redirects with expiration-aligned TTL, negative caching, and PostgreSQL fallback, 07: Async Click ingestion via Apache Kafka (KRaft) with total-click stats, 09: Redis-backed per-IP rate limiting (`429 Too Many Requests`)

**Status:** ready-for-agent

- [ ] Spring Actuator exposes health (liveness/readiness) and Prometheus scrape endpoints without interfering with the `/{shortCode}` redirect namespace (matching the reserved `/actuator` prefix).
- [ ] Micrometer metrics record redirect request latency (with histogram/percentile support), Redis cache hits, cache misses, negative-cache hits, Redis fallback events, Kafka **Click** publish failures, and rate-limit (`429`) rejections.
- [ ] HTTP integration tests verify that health endpoints report service status accurately and that exercising redirects (cache miss, cache hit, negative hit) and rate-limited requests increments the expected Prometheus metrics on the scrape endpoint.
