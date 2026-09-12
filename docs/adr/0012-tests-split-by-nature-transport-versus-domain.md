# ADR-0012. Tests are split by what they check: transport against WireMock, domain from the archive

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0002, ADR-0003, ADR-0011

## Context

Because adapters parse from the archive rather than from the live response (ADR-0002), everything
downstream of intake — interpretation, skills, scoring, lifecycle, projections — is testable with no
HTTP at all: seed a recorded body into the archive and run the pipeline.

The criterion for organising the suite is how much machinery a single rule needs in order to be
checked. Driving every test through WireMock means the test for "a posting becomes gone after three
complete observations" needs four stubbed scenarios for a rule that has nothing to do with HTTP —
slow, and worse, unreadable, because the stub setup hides the rule.

## Decision

- **Transport, against WireMock:** the three explicit timeouts, retries with backoff and jitter on
  idempotent failures only, conditional requests and 304, robots.txt (also served by WireMock),
  pagination truncated mid-way, per-host concurrency limit and delay, a failing host causing all its
  boards to be skipped.
- **Adapters, with no HTTP:** recorded body to postings, for all eight providers, plus a dedicated test
  that Teamtailor's incompleteness flag is set, plus behaviour on a changed schema — a parse error, not
  a silently empty board.
- **Domain, from the archive with no network:** normalisation, similarity key and continuation linking,
  freshness, evergreen detection, skill extraction with synonyms and hierarchy, scoring with breakdown
  and cap, presence transitions across multi-run scenarios, idempotent re-processing of the same fetch,
  partial run failure.
- **Projections, with Testcontainers:** Postgres for nearly everything, as one container reused across
  the suite. Elasticsearch only in search and aggregation tests, because it is expensive to start — and
  the fact that the rest of the domain needs no Elasticsearch container is itself the proof that
  degradation without it works.

Three enabling decisions:

1. **Time is a dependency, not a static call.** Rules like "N complete observations", "older than 21
   days" and "unchanged for M days" are otherwise untestable. The prototype calls the clock directly
   inside its calculations; that is the first thing not to carry over.
2. **Fixtures are recorded real bodies, one set serving two uses:** WireMock serves them in transport
   tests and the archive loads them in domain tests. No duplication.
3. **Recording fixtures is a separate one-off task, not part of the suite.** It is the only thing that
   touches the network. Recorded bodies are trimmed to two or three postings and scrubbed of recruiter
   names and addresses — third-party personal data in a public repository.

The guarantee that no test touches the network is structural rather than a runtime prohibition: the
network is reachable only through Harvesting, and the ArchUnit rule from ADR-0011 forbids creating HTTP
clients anywhere else. In tests, Harvesting points at WireMock or at the archive.

## Consequences

Positive:

- Each rule is checked by the smallest machinery that can check it, so tests read as specifications.
- The suite stays fast enough to run on every change, which is the only way it keeps being run.
- The fixture set doubles as documentation of what each provider actually returns.

Negative, accepted:

- Fixtures must be re-recorded when a provider changes its schema; that is the intended signal, and the
  recording task exists for it.
- A recorded fixture can drift from reality without anything failing, until a live run produces a parse
  error. The parse-error path is therefore itself tested.
