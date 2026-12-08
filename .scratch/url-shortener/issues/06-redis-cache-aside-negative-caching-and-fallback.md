# 06: Redis cache-aside on redirects with expiration-aligned TTL, negative caching, and PostgreSQL fallback

**What to build:** Redis cache-aside on the `GET /{shortCode}` redirect read path so repeat redirects avoid PostgreSQL, with TTL capped at each **Short Link**'s expiration time, short negative caching to protect PostgreSQL from `404`/`410` cache penetration, write-side eviction when new **Custom Aliases** are created, and automatic fallback to PostgreSQL if Redis becomes unavailable.

**Blocked by:** 03: Optional Short Link expiration (`410 Gone`) and permanent Short Code retirement

**Status:** ready-for-agent

- [ ] Redis is added to Docker Compose and configured in Spring Boot for the redirect read path.
- [ ] Active **Short Links** are cached in Redis on cache miss with TTL set to `min(24 hours, expiresAt - now)` (or 24 hours when non-expiring), and served from Redis on subsequent hits while still verifying `expiresAt` against the injected `Clock`.
- [ ] Unknown (`404`) and expired (`410`) lookups populate a short-lived negative cache entry (60 seconds) in Redis so repeated invalid requests do not hit PostgreSQL.
- [ ] Creating a **Short Link** (especially a **Custom Alias**) immediately evicts any existing Redis entry for that **Short Code**, ensuring a recently negatively cached `404` redirects right away once claimed.
- [ ] When Redis is stopped or unreachable, `GET /{shortCode}` and `POST /api/v1/links` degrade gracefully by falling back to PostgreSQL without failing user requests.
- [ ] HTTP integration tests running against PostgreSQL and Redis containers (Testcontainers) verify cache population/hits, expiration-aligned TTL and `410` transition via the `Clock` seam, negative caching + write eviction, and resilience during a Redis outage.
