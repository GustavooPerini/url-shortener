# 01: Tracer bullet — Shorten Destination URL and redirect via obfuscated 7-char Base62 Short Code

**What to build:** A runnable end-to-end URL shortener service in Java 25 and Spring Boot (built with the Maven Wrapper, backed by PostgreSQL via Docker Compose, Spring JDBC, and Flyway) that accepts a valid **Destination URL** via `POST /api/v1/links` and redirects visitors via `GET /{shortCode}`. Each creation produces a distinct **Short Link** with a non-sequential, collision-free 7-character Base62 **Short Code** derived from a PostgreSQL sequence through a reversible permutation, exposed alongside OpenAPI/Swagger UI and RFC 7807 `ProblemDetail` error responses.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] The project builds and runs tests cleanly using the Maven Wrapper (`./mvnw`) on Java 25, with Docker Compose configured for PostgreSQL and Flyway managing the initial `short_link_seq` sequence and `short_links` schema.
- [ ] An injectable `java.time.Clock` bean is wired as the single time seam across the application.
- [ ] `POST /api/v1/links` accepts a valid `http://` or `https://` **Destination URL** (up to 2048 characters) and returns `201 Created` with `shortCode` (7 characters, `[a-zA-Z0-9]`), full `shortUrl`, `destinationUrl`, and `createdAt`.
- [ ] Submitting the same **Destination URL** twice creates two distinct **Short Links** with different **Short Codes** (no deduplication, per ADR 0002).
- [ ] `POST /api/v1/links` rejects malformed URLs, non-HTTP/HTTPS schemes (e.g., `javascript:`, `ftp:`, `file:`), URLs exceeding 2048 characters, and self-shortening URLs pointing to the service's own configured host with `400 Bad Request` in RFC 7807 `ProblemDetail` format.
- [ ] `GET /{shortCode}` returns `302 Found` with the **Destination URL** in `Location` and `Cache-Control: no-store` for an existing **Short Link**, and `404 Not Found` (`ProblemDetail`) for an unknown **Short Code**.
- [ ] OpenAPI specification and interactive Swagger UI are accessible and accurately document the implemented endpoints.
- [ ] Pure codec tests verify bijectivity (round-trip encode/decode), fixed 7-character Base62 output width, and non-sequential distribution across the `62^7` space (ADR 0003).
- [ ] HTTP integration tests running against a real PostgreSQL container (Testcontainers) verify all happy paths, validation errors, non-deduplication, and `404` behavior through the HTTP seam.
