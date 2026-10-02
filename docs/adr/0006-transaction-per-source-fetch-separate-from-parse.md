# ADR-0006. One transaction per source, with intake committed separately from parsing

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0003, ADR-0005

## Context

The prototype commits once, at the very end of a scan, which makes a run atomic but destroys
already-fetched payloads when anything fails mid-run. That contradicts the purpose of the archive:
a raw response cannot be fetched again later, because the board has moved on by then. Everything
else in the system is recomputable from the archive (ADR-0003, ADR-0005).

The criterion is therefore narrow: what must survive a failure. Only the raw response qualifies.

Options considered: one transaction per run; one transaction per source, splitting intake from
parsing; or one transaction per phase, with all fetches first and parsing afterwards. The phase
variant needs its own state machine and leaves ambiguous states when the process dies between
phases, for no benefit at sixty sources.

## Decision

A run is not a transaction. It is an entity, opened at the start and closed at the end.

Per source, two transactions:

1. **Intake.** Snapshots and the fetch outcome. Committed before anything is parsed, so a parse
   failure cannot roll back the archive — which is the entire point of having one.
2. **Interpretation.** Postings, observations, presence projection.

Parsing happens immediately after that source's intake, on the same virtual thread. Deferring the
parse of the whole batch buys nothing, and the offline case is already covered by re-parsing from
the archive.

Supporting rules:

- **Run counters are derived from per-source rows, never incremented in place.** With sources
  processed concurrently, in-place increments produce lost updates and numbers nobody can explain.
- **Natural keys make repetition safe:** a posting is (source, external id); an observation is
  (posting, fetch attempt). The observation key is the fetch attempt rather than the snapshot,
  because a 304 produces an observation without a new snapshot — it references the previous one.
  Re-parsing an old fetch lands on the same key and creates no duplicates.
- **Snapshot insertion must be race-safe.** Bodies are content-addressed, and two sources or two
  attempts can return identical bytes: insert-ignoring-conflict then re-read, not check-then-insert.
- **A run that died is closed at the next start:** a run marked running that nobody holds is marked
  abandoned. This is also where ShedLock stops being decoration — the real scenarios are overlapping
  pods during a rolling update and a manual trigger landing on top of a scheduled run.

## Consequences

Positive:

- "One source failing does not fail the run" holds structurally rather than by careful coding.
- Partial success is a normal outcome, reported as such, instead of an error to explain away.
- A broken adapter is always recoverable: the payload is already committed when parsing blows up.
- Repeating a run, or replaying an old fetch, is idempotent by key rather than by guard clauses.

Negative, accepted:

- An interrupted run leaves some sources processed and others not. That state is already
  representable and visible: fetch outcomes plus the "not confirmed for N days" label from ADR-0005.
- Two transactions per source mean the archive can hold a snapshot that was never successfully
  parsed. That is intentional, and such snapshots are exactly the queue for offline re-parsing.

## Addendum, 2026-10-01: the run as built

A run is started by hand: `--jobradar.scan.mode=run` polls, writes the report and exits; `rebuild` re-parses every
recorded attempt of every active board from the archive, oldest first, recomputes and writes the report, with no
request sent. Both run under a ShedLock lock named `scan`, held in the database; a run first marks every run still
`running` as `abandoned`, since holding the lock means nobody else is running one. The configuration import runs
before either, as the first of the application runners.

Per source, in the order the decision fixes: collect outside any transaction, each exchange committing to the
archive on its own; parse from the archive, outside a transaction too; then one call to `SourceInterpretation.apply`,
a separate component whose transactional method records postings, content versions, observations, attributes,
skills, scores and the adapter's verdict together. A parse error is recorded as its own verdict, with nothing else
written. A rebuild applies postings, content and interpretation only: presence was counted when the attempt ran.

## Addendum, 2026-10-02: commits bounded, a schedule settled and deferred

Rebuilding under new attribute rules derives every content version again, and a large board's interpretation commit
then held its connection longer than the pool lets the other boards wait for one. At most four interpretation commits
run at once (`jobradar.scan.interpretations-at-once`), and the boards behind them wait on a semaphore without a timeout,
leaving connections for the intake commits. The same rebuild found a second starvation: reading an archived body loaded
its host's dictionary inside the row mapper, holding one connection while asking for another; the row is now read
first and unpacked after its connection is returned.

A run is followed by its digest (ADR-0016 addendum of 2026-10-02), and `--jobradar.scan.mode=deliver` sends what waits
in the queue without polling; a digest not delivered ends the process with status 1, so whatever started it can tell.
A rebuild never delivers.

The schedule is settled — weekdays at 11:00, Europe/Bucharest, when the owner reads — and deferred with the deployment:
with no host running the application all day, an in-process scheduler would fire into nothing. Runs are started by
hand meanwhile. With a schedule, ADR-0005's threshold of three complete listings means three working days.
