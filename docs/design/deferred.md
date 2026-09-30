# Deliberately deferred

Everything here was considered and postponed on purpose, with the condition that would bring it back.
A decision made by default is worse than a decision made and written down; this file exists so that
none of these silently becomes the former.

## Scope

| Deferred | What exactly is postponed | Revisit when | ADR |
|---|---|---|---|
| Generic scraping platform | Plugin SPI, item/attribute metamodel, a rule DSL, a second product | A second domain becomes a real recurring need — and only after its first implementation works, so the abstraction comes from two working cases | ADR-0001 |
| Aggregators and local boards (layer 2+) | **No longer deferred** (ADR-0024): boards of many employers are sources. What remains is per board — ejobs.ro and Built In need their parsers, bestjobs.eu and EURES their listing endpoints | Each board's adapter, in order of what it adds | ADR-0024 |
| Multi-user product | Open registration, CV upload, roles, per-tenant isolation, privacy policy, security review | Real demand from real people. The intermediate step is manual invitations for two or three people, without registration and without CVs | ADR-0015 |
| Multiple search intents per person beyond the owner's own | Nothing in the model: intents are already first-class. Only the UI for managing many people's intents is deferred | Together with invitations | ADR-0015 |
| Web push notifications | VAPID keys, service worker, subscription lifecycle | When there is a recipient for whom email and Telegram are not enough | ADR-0015 |
| CV parsing | Extracting a scoring profile from a CV document | Probably never: poor value for the complexity, and it is the only feature that requires storing a CV at all. The questionnaire covers the need | ADR-0015 |

## Sources

Evidence for every row below — what was probed, what answered, and why each candidate was not
connected — is in [source-research.md](source-research.md).

| Deferred | What exactly is postponed | Revisit when | ADR |
|---|---|---|---|
| Sitemap-indexed adapter | Only the implementation. The mechanism is resolved: sitemap index plus per-page extraction, `lastmod` gating (ADR-0021). The generic reader — JSON-LD and microdata — serves ING, Société Générale, Vodafone, NTT DATA, BCR, Allianz, Adobe, Hootsuite, METRO.digital, Glovo and hipo.ro; the labelled-pairs template serves Worldline | The next implementation work: it is the highest-yield parser in source-research.md | ADR-0021 |
| Workday and Taleo adapters | Only the implementation. Workday now has six target employers — LSEG, Worldpay, CrowdStrike, Accenture, SS&C, MassMutual Romania — and answers a `limit` above 20 with HTTP 400 (ADR-0022 addendum). Taleo has Genpact, whose POST body is still to be read from its page code | Workday: tier 2 work with targets. Taleo: when its request shape is established | ADR-0022 |
| Avature template | SuccessFactors and Phenom are resolved: their sites publish complete sitemaps with schema.org pages, so the generic sitemap reader covers them. Avature is per tenant — UniCredit publishes a job sitemap, Siemens only a server-rendered search paged by `folderOffset` | A template adapter, when an Avature employer's yield justifies it | ADR-0014 |
| BambooHR, Breezy, Pinpoint, Rippling | Verification against a live tenant plus per-host robots checks, then an adapter each | When a target company is found on one of them | ADR-0014 |
| Headless rendering | Any browser-driven source | Only if an important source has none of the three structured paths — embedded JSON, an XHR endpoint, schema.org markup. Then a separate ADR, not an open door | ADR-0013 |
| LinkedIn | Everything | Not deferred. Refused, with reasons | ADR-0013 |

## Mechanics

| Deferred | What exactly is postponed | Revisit when | ADR |
|---|---|---|---|
| Snapshot retention | Pruning old bodies while keeping metadata | When the archive approaches a few gigabytes — realistically only with aggregator sources | ADR-0003 |
| Moving bodies to object storage | Same archive abstraction, different backend | Same trigger as above; it is a change inside `harvest`, invisible to the domain | ADR-0003 |
| Application-level snapshot compression | gzip before storing | When TOAST compression stops being enough | ADR-0003 |
| Pruning old result layers | Deleting scores and skill mentions computed with retired rule versions | When storage or query time actually suffers | ADR-0008 |
| Outbox for the search index | Queue-based decoupling of indexing | When a rebuild stops being cheap: millions of documents, or sub-second latency requirements | ADR-0007 |
| Cross-source linking | Merging one position seen in two sources | As soon as boards of many employers produce postings (ADR-0024): until then the same position shows twice. The similarity key is already computed, so this needs no migration | ADR-0004 |
| Continuation linking | Linking a re-published posting to the one it replaces | Can ship slightly later than v1 without migration; the similarity key is stored either way | ADR-0004 |
| Configuration editing through the admin UI | CRUD over companies, profiles, dictionaries | When editing a file and restarting becomes the actual bottleneck | ADR-0009 |
| Rolling updates | Zero-downtime deploys | Production is compose on one host; a deploy is a short restart. Revisit if uptime ever matters to someone other than the owner | ADR-0020 |
| Resilience4j | Circuit breaker as a library | If request volume per source ever grows enough for a sliding window to fill — i.e. a different project | ADR-0019 |

## Known to be imperfect, accepted

- **SmartRecruiters' posting pages rest on HTML**, although its listing turned out to be JSON (ADR-0013
  addendum). The listing is capped at a hundred per query, so each board is a query narrowed to its
  scope, and an attempt above the cap is truncated. The pages will break more often than any feed, and
  must fail loudly rather than report an empty board.
- **Attribute derivation is heuristic** for seniority, employment type and work arrangement. Wrong
  values are inspectable because provenance is stored, and ambiguity yields `unknown`, which never
  excludes (ADR-0018).
- **The "needs a human look" bucket will never be empty** — vacancies with no publication date,
  unknown attributes, or postings from structurally incomplete sources whose fate could not be
  verified.
- **Two deployment descriptions exist** (compose for production, k3s manifests validated in CI) and
  they can drift (ADR-0020).
- **Search and analytics lag by up to one run**, and both go stale together if Elasticsearch is down.
  Collection and history do not (ADR-0007).

## First tasks of the implementation session

The build skeleton (PR #1) closed the second task and the configuration import (PR #5) the first; the
others stand.

1. **Done.** `companies.example.yml`, `scoring-profile.example.yml` and `intents.example.yml` exist in the
   repository root, anonymised, and a test imports them (docs/design/configuration.md).
2. **Done.** ShedLock, Flyway, Testcontainers, Thymeleaf and the rest were verified for Spring Boot 4.1 on
   Java 25; the versions and the evidence are in the ADR-0019 addendum.
3. Record real fixtures for each provider, trimmed and scrubbed of recruiter names and addresses
   (ADR-0012).
4. Build the sitemap-indexed adapter (ADR-0021) with fixtures for both templates: ING's JSON-LD and
   Worldline's labelled pairs, plus the SuccessFactors legacy sitemap namespace and microdata pages. It
   opens about 440 Romanian postings from eleven employers and one board (source-research.md).

## Open threads from the build skeleton

Not postponed features but loose ends the first build left, each with the work that has to pick it up.

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Telegram delivery against rule 4 | An outbound HTTP call to a third-party host that is not harvesting, has nothing to archive and must not wait on a run's politeness | The notification work, before any delivery code | ADR-0011 addendum |
| WireMock on JUnit 6 | **Closed.** `wiremock-standalone` 3.13.2, and its JUnit extension works on JUnit Jupiter 6 | — | ADR-0019 addendum of 2026-09-29 |
| ShedLock library | `harvest.shedlock` exists, the dependency does not | Run orchestration | ADR-0006, ADR-0019 addendum |
| Kubernetes manifests | Manifests, schema validation, `kubectl --dry-run` and the kind deploy in CI are not written yet | The deployment work | ADR-0020 |
| Elasticsearch headroom | Idle, it uses 1.4–1.5 GB of its 1.75 GB container limit — the estimate held, the margin is thin | Deployment, or the first OOM kill. The first lever is a 512 MB heap | ADR-0020 |
| Dynamic agent warning | Mockito's byte-buddy agent attaches itself in the test JVM; the JDK warns now and will refuse by default in a later release | The first test that uses Mockito, or the move past Java 25: load it as a `-javaagent` in Surefire | — |

## Open threads from the domain schema

Loose ends of the `radar` and `person` migrations, each with the work that has to pick it up.

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Presence change events | ADR-0005 rule 6 records a "reappeared" event, and ADR-0016 delivers four kinds of change; the schema has no table for them. They are derivable from the observation journal, so adding one later is an additive migration | The presence work, together with the delta of ADR-0016 | ADR-0005, ADR-0016 |
| Reading scope for a run | **Closed.** A row applies to the runs after the one it names, and `BoardScopes.inForce(board, run)` reads the row with the greatest run below N. Board selection in `radar.scan` calls it | — | ADR-0014 addendum of 2026-09-30 |
| Normalised fields without a version | `posting_content.title_normalised`, `city_normalised` and `company.normalised_name` depend on the normalisation rules but carry no version, unlike `posting.similarity_key`. Either they are recomputed in place with the key, or they move beside it. `company.normalised_name` is a fixed fold for now — no diacritics, lower case — written by the company import | The interpretation work, before the first normalisation rule changes | ADR-0008 |
| What the rule set hash covers | **Closed.** Canonical JSON — keys sorted, absent fields left out, sets sorted by the rule set — hashed with SHA-256 | — | ADR-0008 addendum of 2026-09-30 |
| One writer per table | **Closed.** `TableWritersTest` checks both rules; columns are not told apart, so the column exceptions of modules.md are held by review | — | ADR-0023 addendum |

## Open threads from the intake path

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Abandoned runs | A run left `running` by a process that died is meant to be marked `abandoned` at the next start. That needs to know nobody holds the run, which is ShedLock's job | Run orchestration, with ShedLock | ADR-0006 |
| Robots verdict and source state | **Closed.** A person sets the state through the configuration, `blocked_by_robots` included; the fetcher only records `robots_state` | — | ADR-0014 addendum of 2026-09-30 |
| robots.txt is not retried | One failed read marks the host unreachable for an hour, and so disallowed, unless an earlier copy is cached. Conservative, and cheap to change | The first real source that loses a run to it | RFC 9309, ADR-0013 |
| A host's limit is sized once | A host's semaphore takes the concurrency of the first policy it meets; a policy changed while the application runs takes effect after a restart | When policies change at run time, i.e. with an admin UI for sources | ADR-0019 |
| Content type of a shared snapshot | A snapshot keeps the content type and charset of the first response that carried its body. The page's own `Content-Type` is in `fetch_page.response_headers`, and that is the one to decode with | The first adapter that decodes text | ADR-0003 |

## Open threads from the configuration import

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| The employer of a vacancy on a board of many employers | A board may have no company, but a posting has nowhere yet to keep the employer it names — the raw name and, when matched, a company. Matching names to companies is entity resolution the system does not do | The first adapter for a board of many employers | ADR-0024 |
| The import before the first run | The configuration is imported by an application runner at startup. Nothing schedules runs yet; when something does, the first run must wait until the import has finished | Run orchestration | configuration.md |
| One error per file | Jackson stops at the first error inside a file, so a file with several mistakes shows them one start at a time; checks across files all show at once | If editing the files becomes painful | configuration.md |
| Candidates to probe | Gameloft and Bosch name SmartRecruiters companies whose boards redirect; their JSON search was not probed. UniCredit's, Ericsson's and Axway's posting markup is unchecked | The SmartRecruiters and sitemap adapters, before switching those boards to active | source-research.md |
| Terms of the APIs of boards | Himalayas forbids scraping its site and documents an API whose own terms were not found; peviitor states none | Before the first fetch from either | ADR-0013 point 5 |
