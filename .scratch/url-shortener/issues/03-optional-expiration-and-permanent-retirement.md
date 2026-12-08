# 03: Optional Short Link expiration (`410 Gone`) and permanent Short Code retirement

**What to build:** Optional expiration times on **Short Links** so callers can create temporary links that automatically stop redirecting with `410 Gone` once their expiration time passes, while retaining expired records so retired **Short Codes** (including retired **Custom Aliases**) can never be reassigned to a different **Destination URL**.

**Blocked by:** 01: Tracer bullet — Shorten Destination URL and redirect via obfuscated 7-char Base62 Short Code, 02: Custom Aliases with reserved-path protection and collision retry

**Status:** ready-for-agent

- [ ] `POST /api/v1/links` accepts an optional ISO-8601 UTC `expiresAt` timestamp and returns it in the `201 Created` response; omitting `expiresAt` creates a non-expiring **Short Link**.
- [ ] Supplying an `expiresAt` that is in the past or equal to the current time (according to the injected `Clock`) is rejected with `400 Bad Request` (`ProblemDetail`).
- [ ] `GET /{shortCode}` redirects with `302 Found` before `expiresAt` and immediately returns `410 Gone` (`ProblemDetail`) once the injected `Clock` reaches or passes `expiresAt` (distinguishing expired links from `404 Not Found`).
- [ ] Expired **Short Link** rows are retained in PostgreSQL (never hard-deleted), and attempting to claim an expired **Custom Alias** via `POST /api/v1/links` returns `409 Conflict` (`ProblemDetail`).
- [ ] HTTP integration tests using PostgreSQL (Testcontainers) and the injectable `Clock` seam deterministically verify non-expiring links, active-to-expired transitions (`302` → `410`), non-future `expiresAt` rejection, and permanent retirement of expired **Short Codes** without wall-clock sleeps.
