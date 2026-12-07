# Distinct Short Links Without URL Deduplication

Every request to shorten a **Destination URL** creates a new, distinct **Short Link** with its own **Short Code**, even if the same **Destination URL** was shortened before. This keeps expiration lifecycles and **Click** analytics isolated per link and avoids a painful migration when v2 introduces per-user link ownership and management.

## Considered Options

- **Deduplicate by Destination URL**: Returning an existing **Short Link** for identical **Destination URLs** saves storage, but creates conflicting expiration policies, mixes **Click** statistics across unrelated callers, requires indexing arbitrarily long URLs on the write path, and prevents per-user ownership in v2.
