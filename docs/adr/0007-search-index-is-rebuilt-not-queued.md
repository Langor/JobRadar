# ADR-0007. The search index is rebuilt from truth; only non-derivable side effects get a queue

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately, against the letter of the original requirement
- Follows: ADR-0003, ADR-0006

## Context

The requirement says indexing must not share a transaction with the Postgres write, and that if
asynchronous decoupling is needed it should be a queue table in Postgres rather than a broker. The
underlying goal — Postgres is truth, Elasticsearch is a rebuildable projection, no two-way sync — is
already settled.

The volume is hundreds of documents now and low thousands later. A full rebuild of the index from
Postgres takes seconds.

That changes the analysis. Where a projection is cheap to rebuild, rebuilding is a *stronger*
guarantee than an event log: an outbox guarantees that an event is not lost, while a rebuild
guarantees that the state matches — which also repairs drift, past indexing bugs and mapping
changes. An outbox is justified when rebuilding is expensive (millions of documents), when
sub-second latency is required, or when the projection is not derivable from truth. None of the
three holds here. Building one anyway, to demonstrate familiarity with the pattern, is exactly the
architectural theatre this project is supposed to avoid, and a competent reviewer asks about it.

Options considered: rebuild by watermark; a queue table with `SKIP LOCKED` and a worker; or indexing
straight after each source's commit with no bookkeeping (loses data silently when the index is down).

## Decision

**For Elasticsearch: rebuild by watermark.** At the end of a run, everything that run touched is
indexed. A manual "rebuild the whole index" action exists and doubles as the mapping-migration path
(index into a new index, switch the alias).

**A queue table does appear in this project — for outgoing notifications.** A message sent to
Telegram cannot be rebuilt: it is an external side effect that cannot be replayed and must not be
delivered twice. That needs at-least-once delivery with a de-duplication key, which is precisely
what a queue table is for.

The resulting criterion, which is the thing worth stating in the README: **derivable projections are
rebuilt, non-derivable side effects go through a queue.**

Three details:

1. **The watermark is counted in runs, not timestamps.** Sources are processed concurrently, each in
   its own transaction. With a timestamp watermark, a row stamped before T but committed after the
   watermark passed T is lost forever. Using the run as the unit avoids the commit-ordering trap,
   because the watermark only advances over completed runs.
2. **If Elasticsearch is down the watermark does not advance** and the next run catches up. The
   health endpoint reports the lag in runs. This is the promised degradation: collection continues,
   search falls behind.
3. **Honest correction to the requirement's wording:** since market analytics runs on index
   aggregations, a lagging index also makes analytics stale. The README claim "only search degrades"
   is wrong as written and must say "search and analytics degrade; collection and history do not".

## Consequences

Positive:

- No queue, no worker, no ordering concerns on the search path; fewer moving parts to explain.
- Index drift is not a failure mode: any inconsistency is fixed by a rebuild that costs seconds.
- Mapping changes are routine rather than a migration project.
- The project still demonstrates queue-based decoupling, in the one place where the pattern is
  actually required, with a stated rule for telling the two cases apart.

Negative, accepted:

- Search lags by up to one run; there is no near-real-time indexing. Acceptable at a daily schedule.
- A run that touches many vacancies re-indexes all of them even if only one field changed. At this
  volume, cheaper than tracking finer granularity.
