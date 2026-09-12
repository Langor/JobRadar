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
