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
| Sitemap-indexed adapter | **Built** (package 5): the generic reader — JSON-LD and microdata — and the labelled-pairs template, with the legacy namespace, gzip, `lastmod` gating, the per-run cap and a learned URL pre-filter | — | ADR-0021 and its addendum of 2026-10-01 |
| Taleo adapter | Workday is **built** (package 5). Taleo has Genpact, whose POST body is still to be read from its page code | When its request shape is established | ADR-0022 |
| A search API for Phenom sites | Allianz and Adobe are read through their worldwide sitemaps: Allianz publishes no Romanian one and neither puts a place in its addresses, so every page is fetched once, spread by the cap. The search their pages call would narrow to Romania, but its request was not located | When the first pass of these two costs too much time, or their Romanian yield justifies the search | ADR-0021 addendum of 2026-10-01 |
| Avature template | SuccessFactors and Phenom are resolved: their sites publish complete sitemaps with schema.org pages, so the generic sitemap reader covers them. Avature is per tenant — UniCredit publishes a job sitemap, Siemens only a server-rendered search paged by `folderOffset` | A template adapter, when an Avature employer's yield justifies it | ADR-0014 |
| BambooHR, Breezy, Pinpoint, Rippling | Verification against a live tenant plus per-host robots checks, then an adapter each | When a target company is found on one of them | ADR-0014 |
| Headless rendering | Any browser-driven source | Only if an important source has none of the three structured paths — embedded JSON, an XHR endpoint, schema.org markup. Then a separate ADR, not an open door | ADR-0013 |
| LinkedIn | Everything | Not deferred. Refused, with reasons | ADR-0013 |

## Mechanics

| Deferred | What exactly is postponed | Revisit when | ADR |
|---|---|---|---|
| Snapshot retention | **Built** (package 5): a body is kept while it is the latest answer to its request or younger than thirty days | — | ADR-0003 addendum of 2026-10-01 |
| Moving bodies to object storage | Same archive abstraction, different backend | When the compressed archive approaches a few gigabytes; it is a change inside `harvest`, invisible to the domain | ADR-0003 |
| Application-level snapshot compression | **Built** (package 5): zstd against a dictionary per host, ×89 on posting pages | — | ADR-0003 addendum of 2026-10-01 |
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

The build skeleton (PR #1) closed the second task, the configuration import (PR #5) the first, and the first
report (package 5) the other two.

1. **Done.** `companies.example.yml`, `scoring-profile.example.yml` and `intents.example.yml` exist in the
   repository root, anonymised, and a test imports them (docs/design/configuration.md).
2. **Done.** ShedLock, Flyway, Testcontainers, Thymeleaf and the rest were verified for Spring Boot 4.1 on
   Java 25; the versions and the evidence are in the ADR-0019 addendum.
3. **Done.** Real fixtures for each provider, trimmed and scrubbed of recruiter names and addresses, in
   `src/test/resources/fixtures/`, exported from the archive (ADR-0012).
4. **Done.** The sitemap-indexed adapter (ADR-0021) with fixtures for JSON-LD, labelled pairs, the
   SuccessFactors legacy namespace and microdata pages.

## Open threads from the build skeleton

Not postponed features but loose ends the first build left, each with the work that has to pick it up.

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Telegram delivery against rule 4 | An outbound HTTP call to a third-party host that is not harvesting, has nothing to archive and must not wait on a run's politeness | The notification work, before any delivery code | ADR-0011 addendum |
| WireMock on JUnit 6 | **Closed.** `wiremock-standalone` 3.13.2, and its JUnit extension works on JUnit Jupiter 6 | — | ADR-0019 addendum of 2026-09-29 |
| ShedLock library | **Closed.** A run holds the `scan` lock through ShedLock | — | ADR-0006 addendum of 2026-10-01 |
| Kubernetes manifests | Manifests, schema validation, `kubectl --dry-run` and the kind deploy in CI are not written yet | The deployment work | ADR-0020 |
| Elasticsearch headroom | Idle, it uses 1.4–1.5 GB of its 1.75 GB container limit — the estimate held, the margin is thin | Deployment, or the first OOM kill. The first lever is a 512 MB heap | ADR-0020 |
| Dynamic agent warning | Mockito's byte-buddy agent attaches itself in the test JVM; the JDK warns now and will refuse by default in a later release | The first test that uses Mockito, or the move past Java 25: load it as a `-javaagent` in Surefire | — |

## Open threads from the domain schema

Loose ends of the `radar` and `person` migrations, each with the work that has to pick it up.

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Presence change events | ADR-0005 rule 6 records a "reappeared" event, and ADR-0016 delivers four kinds of change; the schema has no table for them. They are derivable from the observation journal, so adding one later is an additive migration | The presence work, together with the delta of ADR-0016 | ADR-0005, ADR-0016 |
| Reading scope for a run | **Closed.** A row applies to the runs after the one it names, and `BoardScopes.inForce(board, run)` reads the row with the greatest run below N. Board selection in `radar.scan` calls it | — | ADR-0014 addendum of 2026-09-30 |
| Normalised fields without a version | Closed for the city, which is a versioned attribute now. `posting_content.title_normalised` and `company.normalised_name` still carry no version; `company.normalised_name` is a fixed fold written by the company import | The similarity key, before the first normalisation rule changes | ADR-0008, ADR-0018 addendum of 2026-10-01 |
| What the rule set hash covers | **Closed.** Canonical JSON — keys sorted, absent fields left out, sets sorted by the rule set — hashed with SHA-256 | — | ADR-0008 addendum of 2026-09-30 |
| One writer per table | **Closed.** `TableWritersTest` checks both rules; columns are not told apart, so the column exceptions of modules.md are held by review | — | ADR-0023 addendum |

## Open threads from the intake path

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Abandoned runs | **Closed.** A run, holding the lock, first marks every run still `running` as abandoned | — | ADR-0006 addendum of 2026-10-01 |
| Robots verdict and source state | **Closed.** A person sets the state through the configuration, `blocked_by_robots` included; the fetcher only records `robots_state` | — | ADR-0014 addendum of 2026-09-30 |
| robots.txt is not retried | One failed read marks the host unreachable for an hour, and so disallowed, unless an earlier copy is cached. Conservative, and cheap to change | The first real source that loses a run to it | RFC 9309, ADR-0013 |
| A host's limit is sized once | A host's semaphore takes the concurrency of the first policy it meets; a policy changed while the application runs takes effect after a restart | When policies change at run time, i.e. with an admin UI for sources | ADR-0019 |
| Content type of a shared snapshot | **Closed.** An adapter decodes a body by its own page's `Content-Type`, then the snapshot's, then UTF-8 | — | ADR-0003 |

## Open threads from the configuration import

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| The employer of a vacancy on a board of many employers | The raw name is kept in `posting_content.employer_name`. Matching names to companies is entity resolution the system does not do | Cross-source linking, which needs it | ADR-0024 addendum of 2026-10-01 |
| The import before the first run | **Closed** for manual runs: the import is the first application runner and a run the second. A scheduler must keep that order | Scheduled runs | configuration.md |
| One error per file | Jackson stops at the first error inside a file, so a file with several mistakes shows them one start at a time; checks across files all show at once | If editing the files becomes painful | configuration.md |
| Candidates to probe | Gameloft and Bosch name SmartRecruiters companies whose boards redirect; their JSON search was not probed. UniCredit's, Ericsson's and Axway's posting markup is unchecked | The SmartRecruiters and sitemap adapters, before switching those boards to active | source-research.md |
| Terms of the APIs of boards | **Closed.** Himalayas' API asks for a link back and a mention; peviitor publishes none. Both recorded on the boards | — | ADR-0013 addendum of 2026-10-01 |

## Open threads from the first report

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Adobe's newest pages carry no markup | Pages of postings published that day came without `JobPosting` JSON-LD while older pages of the same template carried it, so the board failed loudly for a run. It may be markup Phenom adds later, or a change | The next runs: if it lasts, the adapter reads Phenom's page state instead | ADR-0021 addendum of 2026-10-01 |
| "Needs a look" is large | About 250 vacancies per intent, mostly a level no title word states ("Java Developer") and roles whose stack nothing names ("Software Engineer") | Calibrating the attribute rules on real reports; the table is sorted by score meanwhile | ADR-0018 addendum of 2026-10-01 |
| Presence events and the delta kinds | Appeared, reappeared, changed and disappeared (ADR-0016 point 3), the targeted checks of incomplete sources, the "not confirmed for N days" label | The notification work | ADR-0005 and ADR-0016 addenda of 2026-10-01 |
| Scheduled runs | Runs are started by hand; ShedLock and the import order are ready for a scheduler | Deployment | ADR-0006 addendum of 2026-10-01 |
| A query at the cap | Endava's SmartRecruiters listing answers exactly a hundred, the cap, so it counts as truncated; splitting the board by city would make each query whole | When Endava's postings go missing from reports | ADR-0013 addendum of 2026-09-30 |
| Dates of aggregators | peviitor.ro gives no publication date and no description, so its postings sit under "date unknown" and are seldom scored well; most duplicate company sources | Cross-source linking | ADR-0024 |
| Dictionaries outlive their bodies | A host's dictionary is kept after every body compressed against it is pruned or has moved to a newer dictionary | When dictionaries are a noticeable part of the archive | ADR-0003 addendum of 2026-10-01 |
| The closed vocabularies' package | They live in `radar.interpretation`, which makes interpretation's writer take ids as numbers to avoid a package cycle | When a fourth package needs the vocabularies | ADR-0011 addendum of 2026-10-01 |
| Native access in production | zstd-jni needs `--enable-native-access=ALL-UNNAMED`; the build and the tests pass it, the production image must too | The deployment work | ADR-0019 addendum of 2026-10-01 |
| A content that changes back | A posting whose content goes A, B, then A again keeps B as its latest version, since A exists already; rare, and the next change corrects it | If it shows in a report | ADR-0004 |
| Words that are also names | `oracle` counts the Oracle Database skill in every posting of the company Oracle; aliases matched as written (`REST`, `Spark`) solve this for common words, not for brand names | Calibrating the dictionary | ADR-0010 |
