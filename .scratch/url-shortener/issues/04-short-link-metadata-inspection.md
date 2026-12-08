# 04: Short Link metadata inspection endpoint

**What to build:** A read-only metadata endpoint `GET /api/v1/links/{shortCode}` that lets callers inspect any **Short Link**'s configuration and live lifecycle status (`ACTIVE` or `EXPIRED`) without triggering a redirect or inflating **Click** analytics.

**Blocked by:** 03: Optional Short Link expiration (`410 Gone`) and permanent Short Code retirement

**Status:** ready-for-agent

- [ ] `GET /api/v1/links/{shortCode}` returns `200 OK` with `shortCode`, `shortUrl`, `destinationUrl`, `customAlias` (boolean), `createdAt`, `expiresAt`, and live `status` (`ACTIVE` or `EXPIRED` evaluated against the injected `Clock`).
- [ ] Both active and expired **Short Links** return `200 OK` with the accurate `status` value; unknown **Short Codes** return `404 Not Found` (`ProblemDetail`).
- [ ] Calling `GET /api/v1/links/{shortCode}` does not return a `302` redirect and never records a **Click**.
- [ ] Endpoint schema and response models are documented in OpenAPI / Swagger UI.
- [ ] HTTP integration tests using PostgreSQL (Testcontainers) and the injectable `Clock` seam verify metadata for auto-generated **Short Links**, **Custom Aliases**, transitions from `ACTIVE` to `EXPIRED`, and `404` responses.
