# ADR-0002. Harvesting owns transport and the archive; provider adapters own provider knowledge

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0001

## Context

ADR-0001 created two bounded contexts: Harvesting (domain-agnostic) and Job Radar (core domain).
The contract between them had to be placed somewhere between two extremes.

One extreme puts provider mechanics — pagination, conditional requests, page assembly, the
verdict on whether a board listing is complete — inside Harvesting, leaving the domain with only
a byte-to-field mapping. The argument for it: "SmartRecruiters paginates with limit/offset" and
"Personio serves XML" are facts about sources, not about vacancies, and eight adapters would
otherwise repeat that mechanism.

The other extreme keeps each provider adapter whole, on the domain side, on top of a generic
polite fetcher.

The deciding criterion is the unit of change: things that change together belong together. There
is exactly one change trigger here — a provider changes its schema or its listing rules — and it
hits mechanics and mapping at the same time. The prototype's own history shows the pattern:
Teamtailor's feed returns only the top of the board, Personio puts a legal sub-entity where a
country was expected, Lever keeps requirements in a separate field. Each of those is one edit in
one adapter.

Risk is also asymmetric. If the whole-adapter choice turns out wrong, the symptom is the third or
fourth adapter duplicating pagination, and the cure is extracting a helper inside one module. If
the split-adapter choice turns out wrong, the cure is moving logic across a context boundary.

## Decision

Harvesting provides one capability: *fetch this address politely, as part of this run*. That
covers robots.txt, the three explicit HTTP timeouts, retries with backoff and jitter, per-host
concurrency limit and delay, conditional requests, persisting the raw snapshot, reporting the
outcome, run bookkeeping and source health. A source, to Harvesting, is an identifier, a host, an
address and a policy. The word Greenhouse does not appear in Harvesting.

Each provider adapter lives in Job Radar and owns everything specific to that provider: which
addresses to request, how many pages, how to decide whether the listing is complete, and how to
map fields onto domain concepts.

Two rules make the boundary real:

1. **No adapter touches the network.** Network access exists only through Harvesting, so politeness,
   robots.txt and host limits cannot be bypassed by accident.
2. **Adapters parse from the archive, never from the in-flight response.** Harvesting stores the
   snapshot; the adapter reads the stored snapshot. Offline re-parsing after a schema break is
   therefore not a second code path — it is the normal path with an older snapshot.

Shared mechanics (an offset/limit page cursor, page assembly) are extracted as ordinary helpers
inside the Job Radar context when a second adapter needs them — not promoted into the Harvesting
contract.

## Consequences

Positive:

- One provider, one place to change. A schema break is a single-file edit plus a fixture.
- Replayable parsing comes for free, with no special-case code and no risk that the live path and
  the replay path diverge.
- Politeness is structurally enforced rather than documented.
- Harvesting stays small enough to be described in a paragraph, which is what makes the
  "reusable across domains" claim in the README checkable instead of aspirational.

Negative, accepted:

- Parsing always goes through the archive, so a snapshot must be persisted before it can be
  parsed. A run therefore always writes, even when nothing changed upstream. Mitigated by
  content-hash de-duplication of snapshot bodies (see the raw-storage ADR).
- Some duplication across adapters is tolerated until a third case justifies a helper.
