# 09: Redis-backed per-IP rate limiting (`429 Too Many Requests`)

**What to build:** Configurable Redis-backed per-IP rate limiting protecting link creation (`POST /api/v1/links`) and redirect endpoints from abuse, returning RFC 7807 `429 Too Many Requests` with a `Retry-After` header when limits are exceeded while failing open if Redis is unavailable.

**Blocked by:** 06: Redis cache-aside on redirects with expiration-aligned TTL, negative caching, and PostgreSQL fallback

**Status:** ready-for-agent

- [ ] Per-IP rate limits (configurable per endpoint group, e.g., stricter limits on `POST /api/v1/links` and higher limits on `GET /{shortCode}`) are enforced in Redis using a sliding-window or token-bucket strategy.
- [ ] Requests exceeding the limit receive `429 Too Many Requests` with a `Retry-After` header and an RFC 7807 `ProblemDetail` body.
- [ ] Distinct client IPs have independent rate-limit buckets, and buckets reset cleanly once the rate-limit window elapses.
- [ ] When Redis is unavailable, rate limiting fails open (logs the error and lets traffic continue to PostgreSQL) rather than causing a total outage.
- [ ] HTTP integration tests running against PostgreSQL and Redis containers (Testcontainers) verify normal requests within limits, `429` + `Retry-After` enforcement when exceeded, per-IP isolation, window recovery (via the injectable `Clock` seam or short test window), and fail-open behavior when Redis is down.
