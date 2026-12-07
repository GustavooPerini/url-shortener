# Asynchronous Click Analytics via Apache Kafka

Redirects will emit **Click** events asynchronously to Apache Kafka (running in single-node KRaft mode via Docker Compose), and a background consumer will batch-insert them into PostgreSQL. Decoupling analytics from the redirect critical path keeps `GET /{shortCode}` latency fast and independent of write-database load, while giving hands-on practice with the event-driven pipeline described in Bitly system design architectures.

## Considered Options

- **Synchronous database insert on redirect**: Simple, but turns every read-heavy redirect into a database write and degrades p99 redirect latency.
- **Redis Streams**: Lighter local memory footprint by reusing the Redis container, but skipped in favor of practicing Kafka topics, consumer groups, and batching directly.
- **In-process Spring `@Async` queue**: Zero extra infrastructure, but loses buffered **Clicks** on process crash and does not exercise distributed decoupling.

## Consequences

- **Click** analytics are eventually consistent (a brief lag between redirect and visibility in `/stats`).
- If Kafka is temporarily unreachable, the redirect still succeeds (`302 Found`) and the failure is logged/metered rather than breaking core redirection availability.
