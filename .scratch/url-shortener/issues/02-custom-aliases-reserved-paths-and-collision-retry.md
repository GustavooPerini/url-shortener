# 02: Custom Aliases with reserved-path protection and collision retry

**What to build:** Support for optional human-readable **Custom Aliases** on `POST /api/v1/links` sharing the same case-sensitive `/{shortCode}` redirect namespace as auto-generated **Short Codes**, rejecting reserved application paths and duplicate aliases while safely retrying auto-generation if a generated 7-character **Short Code** ever collides with an already-claimed **Custom Alias**.

**Blocked by:** 01: Tracer bullet — Shorten Destination URL and redirect via obfuscated 7-char Base62 Short Code

**Status:** ready-for-agent

- [ ] `POST /api/v1/links` accepts an optional `customAlias` (3 to 64 characters, `[a-zA-Z0-9_-]`) and creates a **Short Link** reachable at `GET /{customAlias}`.
- [ ] **Custom Alias** lookups and uniqueness checks are case-sensitive (`MyLink` and `mylink` are distinct **Short Codes**).
- [ ] Requesting a **Custom Alias** that violates character or length rules returns `400 Bad Request` (`ProblemDetail`).
- [ ] Requesting a reserved path name (`api`, `actuator`, `swagger-ui`, `v3`, `favicon.ico`, `robots.txt`) as a **Custom Alias** returns `400 Bad Request` (`ProblemDetail`) so service routes cannot be shadowed.
- [ ] Requesting a **Custom Alias** that is already in use returns `409 Conflict` (`ProblemDetail`).
- [ ] If an auto-generated 7-character **Short Code** collides with a previously claimed 7-character **Custom Alias**, the generator automatically advances the PostgreSQL sequence and succeeds without failing the caller's request.
- [ ] HTTP integration tests against PostgreSQL (Testcontainers) verify valid **Custom Alias** creation and redirection, case sensitivity, invalid syntax rejection, reserved-path rejection, `409 Conflict` on duplicates, and generator collision retry.
