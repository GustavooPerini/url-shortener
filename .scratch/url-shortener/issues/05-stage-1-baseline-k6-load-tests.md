# 05: Stage 1 baseline k6 load-test harness

**What to build:** A repeatable Docker-based k6 load-test suite exercising realistic read-heavy URL shortener traffic (roughly 10:1 redirects to link creations, plus `404` unknown and `410` expired lookups) and a recorded Stage 1 PostgreSQL-only performance baseline (throughput and p50/p95/p99 latency) to compare against later caching, async analytics, and rate-limiting stages.

**Blocked by:** 03: Optional Short Link expiration (`410 Gone`) and permanent Short Code retirement

**Status:** ready-for-agent

- [ ] Docker-based k6 load-test configuration runs cleanly against the local Docker Compose stack without requiring a global k6 installation.
- [ ] Load scenarios cover link creation (`POST /api/v1/links`), active redirects (`GET /{shortCode}` without following external redirects), unknown **Short Code** lookups (`404`), and expired **Short Link** lookups (`410`).
- [ ] k6 assertions verify expected HTTP status codes and error rates under sustained load.
- [ ] Stage 1 PostgreSQL-only baseline results (requests/sec and p50/p95/p99 latencies for writes and reads) and exact instructions to reproduce the run are documented in the repository.
