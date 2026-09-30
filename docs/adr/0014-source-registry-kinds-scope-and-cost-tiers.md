# ADR-0014. Source registry: kinds, declared scope, candidate state, three cost tiers

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0009, ADR-0013

## Context

The eight ATS providers named in the original requirements are a starting set, not a complete one. The
September 2026 probing added Luxoft, RemoteOK, WeWorkRemotely, Tremend and Betfair as usable today, and
left a longer list of candidates needing work: Radancy/TalentBrew (which carries ING, Worldline and much
of the corporate segment), Workday, Taleo, Oracle Recruiting, SuccessFactors, BambooHR, Breezy, Pinpoint,
bestjobs.eu, undelucram.ro, peviitor.ro, ejobs.ro, EURES, Endava, Accesa. The list will keep changing, so
the mechanism for adding a source matters more than the list.

Two of the newly usable sources are remote-only boards. They cannot, by construction, contain an onsite
Bucharest vacancy. That makes declared scope a correctness concern rather than a convenience: under
ADR-0005, absence from a complete listing is evidence of disappearance — but only if the source claims to
cover that kind of vacancy in the first place.

## Decision

A source is a registry record: canonical identifier, extraction kind (ADR-0013), address or slug, declared
scope, politeness policy, terms of use, structural completeness, health, state.

**Declared scope** covers country or region, work arrangement (for example remote-only), role family and
language. Two consequences follow from it: which sources a given search polls, and — more importantly — a
source that does not claim to cover a kind of vacancy never participates in the absence count for it.
Scope is consumed by search intents, whose ownership model is decided separately.

**Adding a source costs one of three tiers:**

| Tier | What is added | Cost |
|---|---|---|
| 1 | A source of a known kind: another Greenhouse board, a career site with schema.org markup, an RSS feed | Data only. No code, no deployment |
| 2 | A new provider within a known extraction mechanism: BambooHR, Breezy, a Lever EU host | Adapter, fixtures, test. Deployment |
| 3 | A new extraction mechanism: a listing fetched by POST with a body (Workday, Taleo), a keyed API, cursor pagination | ADR plus an extension of the access policy |

Because the generic schema.org and RSS adapters exist, most new sources land in tier 1.

**Source states:** `CANDIDATE`, `ACTIVE`, `DISABLED`, `BLOCKED_BY_ROBOTS`, `CLOSED`. The candidate state
carries a research verdict and its evidence — what was probed, what answered, why it was not connected.
The research table from the September 2026 sweep becomes data in the system rather than a note in a
markdown file, and the system-state screen shows not only what is connected but what was examined and
rejected, with reasons.

**Scope is retrofit-hostile and therefore introduced now.** Six months of observations recorded without
knowing whether a source claimed to cover a kind of vacancy cannot be reinterpreted later; recomputation
from the archive does not help, because the archive holds bytes, not coverage claims.

## Consequences

Positive:

- Adding a board post-launch is normally a data operation, which is what keeps the tool alive week to week.
- Remote-only and region-specific sources cannot corrupt disappearance decisions.
- Rejected candidates stay visible with their reasons, which is both operationally useful and the honest
  version of "we considered these sources".

Negative, accepted:

- Every source needs its scope declared by hand, and a wrong declaration is a silent error until absence
  decisions look wrong. Scope changes therefore need the same versioned treatment as other rules.
- The registry holds sources that are not used, which invites clutter; the candidate state has to be
  curated or it becomes a graveyard.

## Addendum, 2026-09-29: scope is kept as a history, not as a rule set version

The first data model gave each board scope columns plus a `scope_rules_version_id`. That reference had
nothing to point at: scope arrives with the company import, which is data (ADR-0009), and none of the
five versioned rule sets of ADR-0008 describes it. It would have stayed null forever while looking
like the versioned treatment this ADR asks for.

The versioned treatment is a history instead. `radar.board_scope` holds one row per declared scope,
effective from a run onwards, with a null run meaning from the beginning; the current scope is the
latest row. Run numbers rather than timestamps mark the change, for the reason ADR-0007 gives for
watermarks. The argument above — observations recorded without knowing what a source claimed to
cover cannot be reinterpreted later — applies to changes of scope just as much as to its absence, so
the history is kept from the first row. Scope also gains `languages`, which this ADR lists and the
first data model omitted.

A null restriction covers everything on its axis. An empty array is refused, because it would read as
covering nothing, and a board that covers nothing would silently stop contributing absence evidence.

## Addendum, 2026-09-30: scope after a run, sources without a board, who sets the state

**A scope row applies to the runs after the run it names.** The first addendum said "from a run onwards", but the
configuration is imported between runs, when the next run's id is not yet known. So a row now names the last run
before it (`effective_after_run_id`), null still meaning from the beginning, and the scope in force for run N is
the row with the greatest such run below N. If no run has started since the latest row was written, nobody has
read it, and a change corrects it in place rather than stacking a row no run was ever polled under.

**An address examined without a known way to read it is a source without a board.** It keeps its verdict in the
registry — blocked, or its listing not found — so what was examined stays visible, and becomes a board when a
mechanism is found.

**A person sets a source's state; the fetcher only reports.** States are declared through the configuration,
including `blocked_by_robots` when the research found a robots.txt that closes a listing. The fetcher records its
latest verdict in `robots_state` and never moves the state, because a robots.txt can change back. A candidate must
say why it is not connected, which the schema enforces.

**A board's kind, provider and slug are its identity**, and a board does not move between companies. The address
may change under the same key — a board moving host — but a different tenant is a new board with a new key, or
its postings would be mixed with another tenant's.
