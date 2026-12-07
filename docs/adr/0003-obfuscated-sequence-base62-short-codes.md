# Obfuscated Sequence with 7-Character Base62 Short Codes

Auto-generated **Short Codes** will be derived from a PostgreSQL sequence passed through a reversible permutation (bijection/Feistel cipher over the 7-character Base62 space) and encoded as a fixed-width 7-character Base62 string (`[a-zA-Z0-9]`). This guarantees zero collisions among generated codes across `62^7` (~3.5 trillion) possibilities, prevents callers from enumerating sequential links or inferring total link volume, and provides a clean path to a range-based key generation service later.

## Considered Options

- **Plain sequential counter + Base62**: Simplest, but leaks link volume and lets anyone scrape every **Short Link** by incrementing the code.
- **Snowflake 64-bit ID + Base62**: Stateless across multiple app nodes, but timestamp bits force **Short Codes** to be 10–11 characters long from the first link.
- **Random 7-character Base62 with DB retry**: Non-enumerable and compact, but relies on probabilistic uniqueness and unique-constraint retry loops rather than deterministic collision-free allocation.

## Consequences

- Because **Custom Aliases** share the same case-sensitive `short_code` namespace, a generated code could theoretically match a previously claimed 7-character **Custom Alias**; on a unique-constraint violation, the generator advances to the next sequence value and retries.
