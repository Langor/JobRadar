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

1. Create `companies.example.yml` and `scoring-profile.example.yml` with anonymised values — they are
   referenced by `.gitignore` and by the README but do not exist yet.
2. Verify that ShedLock, Flyway, Testcontainers and Thymeleaf are ready for Spring Boot 4.1 (ADR-0019).
3. Record real fixtures for each provider, trimmed and scrubbed of recruiter names and addresses
   (ADR-0012).
4. Build the sitemap-indexed adapter (ADR-0021) with fixtures for both Radancy templates: ING's JSON-LD
   and Worldline's labelled pairs. It unlocks roughly 180 Bucharest postings from two employers.
