# PostgreSQL as Primary Store

We will use PostgreSQL (accessed via Spring JDBC and managed with Flyway migrations) as the primary database for **Short Links** and **Clicks**. PostgreSQL gives us strict uniqueness constraints for **Short Codes** and **Custom Aliases**, native sequences for collision-free ID generation, straightforward analytical aggregation queries, and a clean relational path for adding user accounts and link ownership in v2.

## Considered Options

- **NoSQL key-value / wide-column store (Cassandra, DynamoDB)**: Common in ultra-large-scale Bitly diagrams for horizontal write scaling, but adds operational complexity locally and makes unique **Custom Alias** checks, analytical `GROUP BY` queries, and v2 relational user ownership harder without a clear v1 need.

## Consequences

- Read-heavy redirect load is absorbed by Redis cache-aside in front of PostgreSQL rather than scaling database reads directly.
- Expired **Short Link** rows are retained (never hard-deleted) so `410 Gone` responses and permanent **Short Code** retirement remain enforceable at the database level.
