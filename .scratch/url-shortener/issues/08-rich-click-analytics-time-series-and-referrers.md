# 08: Rich Click analytics (time-series breakdown, top referrers, and time-range filters)

**What to build:** Full analytical query capabilities on `GET /api/v1/links/{shortCode}/stats` so callers can inspect **Click** volume over time (`HOUR` or `DAY` buckets), view top HTTP referrers, and filter analytics by optional `from` and `to` UTC timestamps.

**Blocked by:** 07: Async Click ingestion via Apache Kafka (KRaft) with total-click stats

**Status:** ready-for-agent

- [ ] `GET /api/v1/links/{shortCode}/stats` supports optional `from` and `to` ISO-8601 UTC query parameters and an optional `granularity` parameter (`HOUR` or `DAY`, defaulting to `DAY`).
- [ ] The response includes `shortCode`, `totalClicks` (within the requested window), `clicksOverTime` (ordered bucket timestamp + click count), and `topReferrers` (referrer + click count, handling missing referrers cleanly).
- [ ] Invalid query parameters (such as `from` after `to`, malformed timestamps, or unsupported `granularity`) return `400 Bad Request` (`ProblemDetail`).
- [ ] Queries execute as indexed PostgreSQL aggregations via Spring JDBC and are documented in OpenAPI / Swagger UI.
- [ ] HTTP integration tests using PostgreSQL, Kafka (Testcontainers), and the injectable `Clock` seam advance time across multiple hours/days and distinct `Referer` headers to verify `clicksOverTime`, `topReferrers`, and `from`/`to` filtering end-to-end.
