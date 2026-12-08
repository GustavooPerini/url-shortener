# 07: Async Click ingestion via Apache Kafka (KRaft) with total-click stats

**What to build:** An asynchronous **Click** analytics pipeline using Apache Kafka (single-node KRaft in Docker Compose) so active `302 Found` redirects emit **Click** events without blocking redirection, a Kafka batch consumer persists **Clicks** into PostgreSQL, and `GET /api/v1/links/{shortCode}/stats` reports `totalClicks` (per ADR 0004).

**Blocked by:** 03: Optional Short Link expiration (`410 Gone`) and permanent Short Code retirement

**Status:** ready-for-agent

- [ ] Apache Kafka (single-node KRaft) is added to Docker Compose and a Flyway migration creates the `clicks` table (`id`, `short_link_id`, `clicked_at`, `referrer`, `user_agent`) with a composite index on `(short_link_id, clicked_at)`.
- [ ] Every active `GET /{shortCode}` redirect (`302 Found`) asynchronously publishes a **Click** event capturing `shortLinkId`, `shortCode`, timestamp from the injected `Clock`, HTTP `Referer`, and `User-Agent` without blocking the redirect response.
- [ ] `404 Not Found` and `410 Gone` responses do not publish **Click** events.
- [ ] A Kafka batch consumer consumes **Click** events in batches and batch-inserts them into PostgreSQL via Spring JDBC.
- [ ] `GET /api/v1/links/{shortCode}/stats` returns `200 OK` with `shortCode` and `totalClicks` (or `404 Not Found` in RFC 7807 `ProblemDetail` format if the **Short Code** does not exist), documented in OpenAPI / Swagger UI.
- [ ] If Kafka is temporarily unreachable, `GET /{shortCode}` still returns `302 Found` cleanly while logging the failed **Click** publish.
- [ ] HTTP integration tests running against PostgreSQL and Kafka (KRaft) containers (Testcontainers) verify end-to-end redirect → Kafka → batch insert → `/stats` `totalClicks`, non-counting of `410`/`404` responses, and `302` resilience when Kafka is unavailable.
