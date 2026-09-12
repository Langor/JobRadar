# ADR-0001. A focused product with a generic harvesting context, not a scraping platform

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately, after considering and rejecting a platform-first design

## Context

The system has one real user with one real need: find backend vacancies on the Romanian
market every week, keep the history, and see what changed. The same repository is also a
work sample: a tech lead will read the code for five to ten minutes and the README in full.

A platform-first alternative was considered seriously: build a domain-agnostic web-watching
platform (fetch designated sites, filter by configurable parameters, store, analyse, notify
on change) and implement job search as the first product on top of it, with concert tracking
and marketplace price tracking as further products.

Three facts decided against it.

**1. Only the acquisition layer is genuinely domain-agnostic.** Reusable across all three
candidate domains: source, host (the unit of politeness: robots.txt, delay, concurrency
limit, failure domain), fetch attempt and its outcome, immutable raw snapshot with replayable
parsing, run with partial success, source health, observation, content fingerprint, change
vocabulary (appeared / changed / disappeared / reappeared), notification delivery. That is
roughly a quarter of the code and the least interesting part of it.

**2. Everything above acquisition diverges per domain.** Identity (company + title + city
with legal-suffix normalisation; versus artist + venue + datetime needing an external artist
registry; versus GTIN/SKU + seller + variant). Lifecycle (absence from a feed is meaningful
for a vacancy, irrelevant for a concert that expires by calendar, and meaningless for a
product that is merely out of stock). Storage shape (append-only content versions versus
dated states versus a downsampled time series). What counts as a change worth a notification.
Cadence and volume. Analytics (two-metric skill frequency is a vacancy concept and nothing
else). Scoring (an explainable candidate-profile score versus a one-line predicate).

**3. Two of the three candidate domains are not buildable under this project's own access
rules.** Marketplaces disallow product pages in robots.txt and forbid scraping in their terms,
and without a headless browser — explicitly out of scope — there is nothing to read. Concert
data lives behind keyed APIs with quotas, which is a different access model from open public
JSON endpoints. The politeness rules of this project were written for ATS endpoints and do not
transfer. A platform built now would, in practice, serve exactly one domain.

The decisive design cost is modelling. A platform needs a generic metamodel — an item with an
attribute bag, plus field, rule and filter types. At that moment the ubiquitous language is
gone: `Vacancy`, `Company`, `SkillMention` and `Score` are replaced by `Entity`, `Attribute`
and `Rule`, invariants move out of the type system into JSONB and runtime config validation,
and the core domain becomes a plugin of a generic subdomain. That inverts the priority that
domain-driven design exists to protect.

A generic change-watcher is also commodity software (changedetection.io, Huginn, Distill). The
differentiation of this project is in the vacancy domain, which is precisely what a platform
would thin out.

## Decision

Build one product — a vacancy radar — as a modular monolith with two bounded contexts:

- **Harvesting**, domain-agnostic. Its vocabulary is source, host, fetch attempt, outcome, raw
  snapshot, run, source health, observation, change. It contains no vacancy vocabulary: the
  words vacancy, company and skill do not appear in it.
- **Job Radar**, the core domain. It depends on Harvesting. Harvesting never depends on it.

The dependency rule is enforced by an architecture test, not by convention, so the claim in the
README is verifiable by the reader.

Deliberately not built: an adapter SPI for third-party plugins, a generic item/attribute
metamodel, a configurable rule or filter DSL, and any second product.

If a second domain ever becomes a real need, the shared model is to be extracted by refactoring
two working implementations, not designed in advance from one implementation and two guesses.

## Consequences

Positive:

- The domain model keeps its own words and its invariants stay in types.
- Scope stays small enough that the tool actually gets used weekly, which is the primary goal.
- The README can state what is reusable, what is not, and why no framework was built — the same
  reasoning already applied to the absence of a message broker. A deliberately omitted framework
  is a stronger signal than a framework nobody needed.

Negative, accepted:

- A second domain would require work that a plugin architecture would (in theory) have saved.
  Given finding 3 above, that saving is largely hypothetical.
- The Harvesting boundary has a cost with no immediate payoff: some indirection exists purely to
  keep the context clean. This is the price of the verifiable claim above.

Revisit when: a second domain with a lawful, key-free or key-based access model becomes a real,
recurring personal need — and only after its first implementation works.
