# ADR-0011. One Maven module, package-level contexts, rules enforced by tests

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0001, ADR-0002

## Context

ADR-0001's central claim — Harvesting contains no vacancy vocabulary and never depends on the domain —
is the main signal a reader takes from this repository. It has to be verifiable rather than asserted.

Three ways to enforce it: one Maven module with package boundaries checked by an architecture test;
two Maven artifacts, where the reverse dependency cannot compile; or Spring Modulith, which verifies
structure and generates module documentation.

Physical separation looks strongest — proof by construction, legible in seconds — but it collides with
one fact of this design: **the database schema is single and shared.** A posting references a fetch
attempt, a vacancy references a snapshot; those are foreign keys from the domain into Harvesting.
Flyway migrations are therefore coupled and ordered across the two, and neither artifact owns the
schema. Splitting artifacts to advertise independence while sharing a schema is less honest than one
module with enforced rules, and it invites the question "why two artifacts for one deployable with one
schema", which has no good answer.

Spring Modulith's main value is event-based decoupling between modules and an event publication
registry. Queue-based decoupling was deliberately rejected on the indexing path (ADR-0007), and
in-process events between two contexts at this size are indirection without benefit. Generated module
documentation does not pay for another dependency to explain.

## Decision

One Maven module. Contexts are packages. Five rules are enforced by an architecture test:

1. Harvesting depends on no domain package.
2. Schema foreign keys point the same way as code dependencies: domain to Harvesting, never back.
3. Provider adapters are the only place where the words Greenhouse, Lever and the other six appear.
4. The web layer depends on the domain; nothing depends on the web layer.
5. No cycles between domain packages.

Domain packages: source adapters and discovery; companies and boards; vacancies with postings,
grouping and the presence projection; interpretation (normalisation, skills, derived attributes);
scoring; market slices; the index projection; reports and delta; notifications; web. Run orchestration
lives in the domain; bookkeeping of fetches and snapshots lives in Harvesting.

## Consequences

Positive:

- The boundary claim is machine-checked, and the check is a single readable test.
- Migrations stay in one place, which matches the fact that there is one schema.
- Build stays fast and the project stays legible: no parent POM ceremony for a single deployable.

Negative, accepted:

- Enforcement is at test time, not compile time; someone who deletes the test can break the boundary.
- Package-level boundaries rely on discipline about visibility, since Java package-private does not
  span sub-packages.

Revisit when: Harvesting needs to be reused by a second real domain. The move is mechanical, and only
then does it earn its own schema.

## Addendum, 2026-09-13: how each rule is actually checked

"Enforced by an architecture test" is literally true of three rules and needs qualifying for two. Rule by
rule:

| Rule | Check | Why this form |
|---|---|---|
| 1. Harvesting depends on no domain package | ArchUnit, plus a source scan of `harvest` for the words vacancy, company and skill | Dependencies are visible in bytecode; vocabulary lives in comments and literals |
| 2. Foreign keys point the same way as code | A test that reads the Flyway migrations: a `harvest` table may reference only `harvest`, a `radar` table `radar` and `harvest`, a `person` table any of the three. Unqualified table names in DDL are rejected | Bytecode knows nothing about the schema. Rejecting unqualified names closes the obvious bypass through `search_path` |
| 3. Provider names only in `radar.adapter` | ArchUnit over class, field and method names, plus a source scan of `src/main` | ArchUnit cannot see string literals or comments. Matching is on whole words after splitting camel case, so `leverage` is not Lever while `SmartRecruitersClient` is caught — invariant 12 applied to the test itself |
| 4. No HTTP client outside `harvest.fetch` | ArchUnit: no dependency on `java.net.http`, `URLConnection`, sockets or socket factories, Spring's client packages, Apache HttpClient, OkHttp, the Jetty or Reactor Netty clients, or Elasticsearch's low-level REST client; no call to `URL.openStream` | — |
| 5. `web` is a leaf; no cycles between domain packages | ArchUnit | — |

Both scanners are themselves tested against deliberate violations, so a scanner that silently matches
nothing fails instead of passing.

**Rule 4 needs its scope stated.** It protects third-party hosts — politeness, robots.txt, host limits —
not the system's own infrastructure. JDBC to Postgres is outside it. So is the typed Elasticsearch
client, which Spring Boot constructs and the domain only injects. Constructing Elasticsearch's low-level
REST client, which is what could point it at an arbitrary host, is forbidden like any other client.

**One case in the design does not fit rule 4 as written**, and is recorded here rather than discovered
later: **Telegram delivery** in `radar.notify` is an outbound HTTP call to a third-party host. It is not
harvesting, has nothing to archive, and must not be subject to a run's politeness. It is not decided
here. When the notification work starts, it needs either a named exception to rule 4 or a second,
deliberately narrow outbound client — and an ADR saying which.

**Two further rules share the test**, because an invariant that nothing checks is only a comment:

- **Time is injected (invariant 9).** No call to the no-argument `now()` of the `java.time` types,
  `System.currentTimeMillis()`, `Calendar.getInstance()` or `new Date()` anywhere; `Clock.systemUTC()` and
  `Clock.systemDefaultZone()` only in the one place that builds the application's `Clock` bean.
  `System.nanoTime()` stays allowed: it measures elapsed time and cannot make a date-based rule untestable.
- **The package layout is the one in `docs/design/modules.md`.** The direct children of `harvest` and
  `radar` are exactly the documented ones. This is also what keeps the other rules honest while most
  domain packages are still empty: ArchUnit cannot tell an empty package from a misspelled pattern, and
  the layout check can.

## Addendum, 2026-10-01: interpretation takes content and postings by number

`radar.company` speaks the vocabularies `radar.interpretation` defines, postings belong to boards, and interpretation
stores its results against content versions of postings: typed ids of `radar.posting` in interpretation's writer
closed a circle of three packages, which the slice rule refuses. Interpretation's writer therefore takes the id of a
content version and of a posting as numbers, its only such place. Moving the closed vocabularies into a leaf package
of their own would be the cleaner cut; it is a change to the package tree, left for when a fourth package needs them.

## Addendum, 2026-10-02: delivery, the one exception to rule 4

ADR-0025 decides what the addendum of 2026-09-13 left open. `radar.notify.TelegramBotApi` is the one class outside
`harvest.fetch` that may depend on a network client; the architecture test names it, checks that it depends on nothing
in `harvest`, and a client planted beside it in `radar.notify` fails the build.
