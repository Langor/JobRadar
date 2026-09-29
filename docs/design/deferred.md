# Deliberately deferred

Everything here was considered and postponed on purpose, with the condition that would bring it back.
A decision made by default is worse than a decision made and written down; this file exists so that
none of these silently becomes the former.

## Scope

| Deferred | What exactly is postponed | Revisit when | ADR |
|---|---|---|---|
| Generic scraping platform | Plugin SPI, item/attribute metamodel, a rule DSL, a second product | A second domain becomes a real recurring need — and only after its first implementation works, so the abstraction comes from two working cases | ADR-0001 |
| Aggregators and local boards (layer 2+) | ejobs.ro, bestjobs.eu, peviitor.ro, devjobsscanner, EURES | After the connected sources stop being the bottleneck; cross-source linking becomes real at the same time | ADR-0013 |
| Multi-user product | Open registration, CV upload, roles, per-tenant isolation, privacy policy, security review | Real demand from real people. The intermediate step is manual invitations for two or three people, without registration and without CVs | ADR-0015 |
| Multiple search intents per person beyond the owner's own | Nothing in the model: intents are already first-class. Only the UI for managing many people's intents is deferred | Together with invitations | ADR-0015 |
| Web push notifications | VAPID keys, service worker, subscription lifecycle | When there is a recipient for whom email and Telegram are not enough | ADR-0015 |
| CV parsing | Extracting a scoring profile from a CV document | Probably never: poor value for the complexity, and it is the only feature that requires storing a CV at all. The questionnaire covers the need | ADR-0015 |

## Sources

Evidence for every row below — what was probed, what answered, and why each candidate was not
connected — is in [source-research.md](source-research.md).

| Deferred | What exactly is postponed | Revisit when | ADR |
|---|---|---|---|
| Radancy / TalentBrew adapter | Only the implementation. The mechanism is resolved: sitemap index plus per-page extraction, two template variants, `lastmod` gating (ADR-0021). ING needs no parsing code at all — it publishes JSON-LD | Implementation session; it is tier 2 work now | ADR-0021 |
| Workday and Taleo adapters | Only the implementation. The mechanism is known and the contract now supports it: a POST with a JSON body, `limit` capped at 20 with a silent zero above it (ADR-0022). No target employer has been found on Workday yet, so this waits for one | When a target employer turns up on either; tier 2 work | ADR-0022 |
| SuccessFactors, Phenom People, Avature | Vendors confirmed behind Vodafone, NTT DATA Romania, Allianz and Siemens, listing mechanism unknown for all three | Each needs its own investigation; see `source-research.md` | ADR-0014 |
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
| Cross-source linking | Merging one position seen in two sources | With layer 2 sources. The similarity key is already computed, so this needs no migration | ADR-0004 |
| Continuation linking | Linking a re-published posting to the one it replaces | Can ship slightly later than v1 without migration; the similarity key is stored either way | ADR-0004 |
| Configuration editing through the admin UI | CRUD over companies, profiles, dictionaries | When editing a file and restarting becomes the actual bottleneck | ADR-0009 |
| Rolling updates | Zero-downtime deploys | Production is compose on one host; a deploy is a short restart. Revisit if uptime ever matters to someone other than the owner | ADR-0020 |
| Resilience4j | Circuit breaker as a library | If request volume per source ever grows enough for a sliding window to fill — i.e. a different project | ADR-0019 |

## Known to be imperfect, accepted

- **SmartRecruiters rests on CSS selectors** and will break more often than any other adapter. It is
  included because it is six of the eight ATS-reachable vacancies in the market survey, and it must
  fail loudly rather than report an empty board (ADR-0013).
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

The build skeleton (PR #1) closed the second task; the others stand.

1. Create `companies.example.yml` and `scoring-profile.example.yml` with anonymised values — they are
   referenced by `.gitignore` and by the README but do not exist yet.
2. **Done.** ShedLock, Flyway, Testcontainers, Thymeleaf and the rest were verified for Spring Boot 4.1 on
   Java 25; the versions and the evidence are in the ADR-0019 addendum.
3. Record real fixtures for each provider, trimmed and scrubbed of recruiter names and addresses
   (ADR-0012).
4. Build the sitemap-indexed adapter (ADR-0021) with fixtures for both Radancy templates: ING's JSON-LD
   and Worldline's labelled pairs. It unlocks roughly 180 Bucharest postings from two employers.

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
| Reading scope for a run | `radar.board_scope` is a history, and nothing reads it yet. The scope in force for run N is the row with the greatest `effective_from_run_id` not above N, a null run counting as the lowest | Board selection in `radar.scan`, and presence if absence ever depends on scope | ADR-0014 addendum |
| Normalised fields without a version | `posting_content.title_normalised`, `city_normalised` and `company.normalised_name` depend on the normalisation rules but carry no version, unlike `posting.similarity_key`. Either they are recomputed in place with the key, or they move beside it | The interpretation work, before the first normalisation rule changes | ADR-0008 |
| What the rule set hash covers | `content_hash` is computed by the application. Over the file's bytes, reformatting a file registers a new version; over canonical content, it does not. The second is the intended meaning | Rule set registration on startup | ADR-0008 |
| One writer per table | **Closed.** `TableWritersTest` checks both rules; columns are not told apart, so the column exceptions of modules.md are held by review | — | ADR-0023 addendum |

## Open threads from the intake path

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Abandoned runs | A run left `running` by a process that died is meant to be marked `abandoned` at the next start. That needs to know nobody holds the run, which is ShedLock's job | Run orchestration, with ShedLock | ADR-0006 |
| Robots verdict and source state | `robots_state` records the latest verdict on a source's requests; `state` never moves to `blocked_by_robots` by itself, because a robots.txt can change back | The source registry work: deciding when a blocked verdict becomes a state, and who confirms it | ADR-0014 |
| robots.txt is not retried | One failed read marks the host unreachable for an hour, and so disallowed, unless an earlier copy is cached. Conservative, and cheap to change | The first real source that loses a run to it | RFC 9309, ADR-0013 |
| A host's limit is sized once | A host's semaphore takes the concurrency of the first policy it meets; a policy changed while the application runs takes effect after a restart | When policies change at run time, i.e. with an admin UI for sources | ADR-0019 |
| Content type of a shared snapshot | A snapshot keeps the content type and charset of the first response that carried its body. The page's own `Content-Type` is in `fetch_page.response_headers`, and that is the one to decode with | The first adapter that decodes text | ADR-0003 |
