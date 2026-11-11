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

## Addendum, 2026-11-11: the index as built

**A pass writes every vacancy, not what the run touched.** The decision above indexes "everything that run touched".
Measured on the archive of run 33, that is nearly everything: a run observes each posting its listings show, about
9,500 of 14,444 vacancies, a rule change derives every attribute again, and presence moves the rest. Telling the
touched from the untouched would cost more than writing them: a whole pass over 14,444 vacancies takes 25 seconds and
leaves an index of 84 MB. So `SearchIndex.fill` writes every vacancy under a name of its own for the pass, then removes
the documents the pass did not write. That is the rebuild this ADR calls the stronger guarantee, done every time.

**The watermark stays, for what it is still needed for.** `radar.projection_state` records the latest closed run the
index followed, and moves only after a whole pass (`ProjectionState`). With the engine down nothing moves; the lag is
the runs closed since, a run's report says so in its notes, and the next pass repairs the index without any catching
up to do. The health endpoint that was to report the lag waits for the deployment: runs are started by hand with no
web server.

**A mapping change is a constant.** Readers ask the alias `jobradar-vacancies`; the index behind it is named by
`SearchIndex.MAPPING_VERSION`. A pass under a new version fills a new index, points the alias at it and deletes the
old one, so one index is kept and the disk it takes is bounded by the vacancies there are. The mapping is strict: a
field the document writes and the mapping does not declare is refused, not guessed at.

**The document is the report's vacancy.** `radar.report.Catalogue` assembles every vacancy group by the rules the
report uses — the employer's own posting leads, a copy fills what it leaves unknown — and the index is built from
that and nothing else, as the digest is from `Findings` (ADR-0016). Considered and not done: moving the assembly out
of `radar.report` into a package of its own. The precedent of the digest covers the need, and the move would have
touched every class of the report for no change in behaviour. Descriptions are read a batch of 300 at a time: all of
them at once are 60 MB of text, which the process should not hold for an index it writes in batches.

**Where it runs.** After a run or a rebuild has linked and pruned, before the report, and by itself with
`--jobradar.scan.mode=reindex`, which exits with status 1 when the engine did not answer. A run whose index could
not be written still writes its report and delivers its digest.

**Search** (`VacancySearch`) reads the alias: every word asked must be found, each in any of the title, employer,
skills, places and description, with stemmed English and Russian beside the plain text; exact filters narrow by what
interpretation derived, by presence, by publication date, by the market gate and by a profile version's score.
The engine escapes the passages it returns, so a board's markup in a description stays text. It is served as JSON
under `/api/search` and as one plain page under `/search`, by the application started with no scan mode; the server
listens on the loopback interface unless `JOBRADAR_BIND_ADDRESS` says otherwise, since the page shows a person's
scores and asks for no sign-in yet.
