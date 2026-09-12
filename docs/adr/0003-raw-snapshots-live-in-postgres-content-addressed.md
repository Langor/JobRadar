# ADR-0003. Raw snapshots live in Postgres, content-addressed

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0002

## Context

ADR-0002 made the archive load-bearing: adapters parse from stored snapshots, never from the
in-flight response, so a snapshot must be written before anything can be parsed.

Volume, estimated from observed payloads: a full job description is 10-15 KB of text, so a board
listing with descriptions is 20-100 KB typically and 300-500 KB for a large board. Sixty sources
is roughly 6 MB per run, about 2 GB per year uncompressed, 200-250 MB compressed. With bodies
de-duplicated by content hash — most boards do not change every day — the realistic figure is
30-80 MB per year.

At that size the choice is not about capacity. The criterion is consistency and backup.

Options considered:

- **Bodies in Postgres.** One database, one backup, one transaction.
- **Bodies on a volume or in object storage, metadata in Postgres.** The database stays small and
  bodies stream, at the cost of two stores that can drift apart.
- **No raw storage, only parsed rows.** Rejected: replayable parsing is a requirement, and without
  the body there is nothing to replay.

## Decision

Snapshot bodies are stored in Postgres as `bytea`, addressed by the SHA-256 of the body, so an
unchanged board costs one row reference rather than another copy of the payload.

Along with it:

1. **A snapshot is one HTTP response, not one board.** A fetch attempt is an ordered set of
   snapshots plus an outcome and a completeness verdict. Pagination cannot be modelled otherwise.
2. **Response bytes are stored as received** — after transport decompression, before any decoding
   to text — together with URL, status, response headers (`ETag`, `Last-Modified`, `Content-Type`),
   the declared charset, and request and response timestamps. Decoding before storing would make
   replay a reconstruction rather than a reproduction.
3. **No application-level compression in v1.** Postgres TOAST compression is enough at this size,
   and an uncompressed body can be inspected with a plain query. Compression is a later knob.
4. **A 304 response and an unchanged body are the same case in the model:** no new body, the fetch
   references the existing hash.
5. **No retention policy in v1.** Everything is kept; pruning old bodies while keeping metadata is
   deliberately deferred.

## Consequences

Positive:

- `pg_dump` is a complete backup of the system, including the archive.
- Snapshot and observation are written in one transaction, so "the reference exists but the body is
  gone" is not a reachable state. The whole class of orphaned files and dangling references does
  not exist.
- The re-parse test needs no filesystem: Testcontainers with Postgres covers the archive too.
- Re-running against unchanged boards costs almost no storage.

Negative, accepted:

- The database grows and logical backups get slower. Irrelevant at tens of megabytes per year;
  when it stops being irrelevant, retention is the first answer.
- Large bodies in the main database share buffer cache with query workload. At this volume and
  cadence, not a real contention.

Revisit when: the archive approaches a few gigabytes (realistically, only if aggregator sources
are added). The fix is to move bodies behind the same archive abstraction into object storage,
which is a change inside Harvesting and invisible to the domain.
