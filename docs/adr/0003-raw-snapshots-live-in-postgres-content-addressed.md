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

## Addendum, 2026-10-01: bodies compressed against their site, and kept for a window

The first three runs with sitemap-indexed sources archived 1.36 GB of bodies, 248 MB on disk after TOAST, and 89 % of
it was posting pages of four career sites. Measured on sixty of those pages: 629 KB each as received, 81 KB with
gzip, and 7.6 KB when compressed as a set, because 98 % of every page is its site's template. The `JobPosting`
markup a page is read for is 8.7 KB. What point 3 deferred — application-level compression, once TOAST stops being
enough — has arrived, and so has the retention of point 5.

**Compression with a dictionary per host.** Each body is compressed with zstd, level 9, against a dictionary of its
host and media type: a body that host served earlier, stored once in `harvest.snapshot_dictionary`. Measured on the
same pages: ×89 at 60 MB/s, where the same level without a dictionary gives ×10 and level 19 gains 12 % at an eighth
of the speed. A body over 64 KB that packs worse than a quarter against its dictionary becomes the host's next
dictionary, at most once a day, so a redesigned site is followed. Bodies under 2 KB are stored as they came. The
archive of the first four runs went from 248 MB on disk to 30 MB plus 4.6 MB of dictionaries.

What does not change: a body is still addressed by the SHA-256 of the bytes received, a read gives those bytes back
exactly, and adapters see no difference. What changes: the database can no longer check the hash of a compressed
body, so that constraint holds only for bodies stored as received, and the archive checks every body it reads against
its hash and fails loudly on a mismatch. Bodies archived before compression are compressed at the start of the next
run, a batch per transaction.

**A retention window of thirty days.** A body is kept while it is the latest answer to its request — what the next
conditional request and the next re-parse need — or while any page referred to it within the window. After that the
body is removed while the row, its hash, size and pages stay (`pruned_at`). The archive then holds one copy of what
is live plus a month, instead of every version ever received. The cost is stated rather than hidden: an attempt whose
bodies are gone cannot be parsed again, and a re-parse skips it. Re-parsing after a broken adapter, the reason the
archive exists, needs the recent past, which the window keeps.

## Addendum, 2026-10-05: a followed page is kept for the window only

A page read by following a copy's link to a host no board declares (ADR-0026) is archived as any page is, under the
source registered for its host. Its body is kept for the thirty days, not as the latest answer to its request beyond
them: what it said is in the content version of the copy it described, and the latest answer to every address ever
followed would otherwise be kept for good — one page more for every copy a board of many employers ever listed. A
re-parse past the window cannot read such a page again; the copy keeps what it was given.

## Addendum, 2026-12-21: a pruned body comes back with its bytes

Run 50 stopped on a pruned body. Bodies are stored once, by their hash, and a page fetched that day had the bytes of
one archived on 9 November and pruned on 10 December: a copy's page on a host that answers more than one address
alike. The store found the row and kept it empty, so the answer just received could not be read, and the run ended
with no report and no digest.

**Storing bytes a pruned row stands for writes the body back**, under the same id, and clears `pruned_at`. A kept
body is not rewritten. The retention rule then keeps it as it keeps any body a recent page refers to.

**A response whose body was pruned offers no validators.** A `304` carries no body to write back, so a request with
nothing kept behind it goes unconditional. This had not happened: it follows from the same rule, and a followed host,
whose pages are not kept past the window, is where it would.
