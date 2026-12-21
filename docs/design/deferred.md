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
| Email delivery | The channel is in the model and the intents file accepts it; nothing sends mail. A second channel is a second named class beside the Telegram one, an SMTP library and an ADR-0019 addendum | When the owner wants the digest by mail as well | ADR-0015, ADR-0025 |
| Scheduled runs | The schedule is settled — weekdays at 11:00, Europe/Bucharest — and an in-process scheduler with ShedLock is the plan; runs are started by hand until something runs all day | The deployment | ADR-0006 addendum of 2026-10-02 |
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
| Pruning old result layers | **Built** (package 11): the layers in force and the ones before them are kept, older ones removed after a run or a rebuild | — | ADR-0008 addendum of 2026-11-11 |
| Outbox for the search index | Queue-based decoupling of indexing | When a rebuild stops being cheap: millions of documents, or sub-second latency requirements | ADR-0007 |
| Cross-source linking | **Built** (package 7): links by address and by a one-to-one likeness, groups as their projection, a vacancy shown once through the employer's own posting | — | ADR-0004 addendum of 2026-10-05 |
| Continuation linking | **Built** (package 8): on a board with complete listings, a posting published again within fourteen days of the one its listing went without continues it | — | ADR-0004 addendum of 2026-10-05 (package 8) |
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
| Telegram delivery against rule 4 | **Closed.** `radar.notify.TelegramBotApi` is the one named exception, its host configuration and its token the environment's | — | ADR-0025 |
| WireMock on JUnit 6 | **Closed.** `wiremock-standalone` 3.13.2, and its JUnit extension works on JUnit Jupiter 6 | — | ADR-0019 addendum of 2026-09-29 |
| ShedLock library | **Closed.** A run holds the `scan` lock through ShedLock | — | ADR-0006 addendum of 2026-10-01 |
| Kubernetes manifests | Manifests, schema validation, `kubectl --dry-run` and the kind deploy in CI are not written yet | The deployment work | ADR-0020 |
| Elasticsearch headroom | Idle, it uses 1.4–1.5 GB of its 1.75 GB container limit — the estimate held, the margin is thin | Deployment, or the first OOM kill. The first lever is a 512 MB heap | ADR-0020 |
| Dynamic agent warning | Mockito's byte-buddy agent attaches itself in the test JVM; the JDK warns now and will refuse by default in a later release | The first test that uses Mockito, or the move past Java 25: load it as a `-javaagent` in Surefire | — |

## Open threads from the domain schema

Loose ends of the `radar` and `person` migrations, each with the work that has to pick it up.

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Presence change events | **Closed.** `radar.presence_event` (V8) | — | ADR-0005 addendum of 2026-10-02 |
| Reading scope for a run | **Closed.** A row applies to the runs after the one it names, and `BoardScopes.inForce(board, run)` reads the row with the greatest run below N. Board selection in `radar.scan` calls it | — | ADR-0014 addendum of 2026-09-30 |
| Normalised fields without a version | Closed for the city, a versioned attribute, and for the similarity key, which names its normalisation version. `posting_content.title_normalised` is never written and `company.normalised_name` is a fixed fold nothing compares by; names and titles are compared under the normalisation rules | The next migration touching those tables, which can drop them | ADR-0008, ADR-0004 addendum of 2026-10-05 |
| What the rule set hash covers | **Closed.** Canonical JSON — keys sorted, absent fields left out, sets sorted by the rule set — hashed with SHA-256 | — | ADR-0008 addendum of 2026-09-30 |
| One writer per table | **Closed.** `TableWritersTest` checks both rules; columns are not told apart, so the column exceptions of modules.md are held by review | — | ADR-0023 addendum |

## Open threads from the intake path

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Abandoned runs | **Closed.** A run, holding the lock, first marks every run still `running` as abandoned | — | ADR-0006 addendum of 2026-10-01 |
| Robots verdict and source state | **Closed.** A person sets the state through the configuration, `blocked_by_robots` included; the fetcher only records `robots_state` | — | ADR-0014 addendum of 2026-09-30 |
| robots.txt is not retried | **Narrowed** (22 October, after Deutsche Bank lost run 21 to it): a failed read keeps the host's last answer, a file or that it has none, and an attempt refused for want of one is a transient error, not a block. A host never read before is still closed for an hour by one failed read | A source that loses a run to a host it never read before | RFC 9309, ADR-0013 addendum of 2026-10-22 |
| A host's limit is sized once | A host's semaphore takes the concurrency of the first policy it meets; a policy changed while the application runs takes effect after a restart | When policies change at run time, i.e. with an admin UI for sources | ADR-0019 |
| Content type of a shared snapshot | **Closed.** An adapter decodes a body by its own page's `Content-Type`, then the snapshot's, then UTF-8 | — | ADR-0003 |

## Open threads from the configuration import

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| The employer of a vacancy on a board of many employers | **Closed** as far as linking needs: the raw name is kept, and is matched whole, without its legal form, to the names the owner lists for a company (`also-known-as`). A name no company goes by stays the employer as written | — | ADR-0004 and ADR-0024 addenda of 2026-10-05 |
| The import before the first run | **Closed** for manual runs: the import is the first application runner and a run the second. A scheduler must keep that order | Scheduled runs | configuration.md |
| One error per file | Jackson stops at the first error inside a file, so a file with several mistakes shows them one start at a time; checks across files all show at once | If editing the files becomes painful | configuration.md |
| Candidates to probe | Gameloft and Bosch name SmartRecruiters companies whose boards redirect; their JSON search was not probed. UniCredit's, Ericsson's and Axway's posting markup is unchecked | The SmartRecruiters and sitemap adapters, before switching those boards to active | source-research.md |
| Terms of the APIs of boards | **Closed.** Himalayas' API asks for a link back and a mention; peviitor publishes none. Both recorded on the boards | — | ADR-0013 addendum of 2026-10-01 |

## Open threads from the first report

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Adobe's newest pages carry no markup | **Closed.** It lasted; a Phenom page is read from its page state, and dated by the first day it was posted | — | ADR-0021 addendum of 2026-10-02 |
| "Needs a look" is large | **Closed** (package 9): an unknown level asks for no look, and an unknown role or stack is a match from the score an intent names; role, stack, language and reach are read more often. On run 10's archive: 164 to 48 in the Bucharest intent, 106 to 52 in the remote one. What is left: low-scoring vacancies of unknown role or stack, remote ones that say nothing of where from, and the remote intent's postings that say nothing of remote work | — | ADR-0016 and ADR-0018 addenda of 2026-10-08 |
| Presence events and the delta kinds | **Closed** but for the targeted checks of incomplete sources (ADR-0005 rule 3), which still never reach `GONE` | Targeted checks: when an incomplete source's closed postings crowd a report | ADR-0005 and ADR-0016 addenda of 2026-10-02 |
| Scheduled runs | Moved to the scope table: settled, waiting for the deployment | The deployment | ADR-0006 addendum of 2026-10-02 |
| A query at the cap | Endava's SmartRecruiters listing answers exactly a hundred, the cap, so it counts as truncated; splitting the board by city would make each query whole | When Endava's postings go missing from reports | ADR-0013 addendum of 2026-09-30 |
| Dates of aggregators | **Closed** where the page a copy links has markup: it gives the copy its date and description (ADR-0026). A copy whose page has none still sits under "date unknown" | — | ADR-0026 |
| Dictionaries outlive their bodies | A host's dictionary is kept after every body compressed against it is pruned or has moved to a newer dictionary | When dictionaries are a noticeable part of the archive | ADR-0003 addendum of 2026-10-01 |
| The closed vocabularies' package | They live in `radar.interpretation`, which makes interpretation's writer take ids as numbers to avoid a package cycle | When a fourth package needs the vocabularies | ADR-0011 addendum of 2026-10-01 |
| Native access in production | zstd-jni needs `--enable-native-access=ALL-UNNAMED`; the build and the tests pass it, the production image must too | The deployment work | ADR-0019 addendum of 2026-10-01 |
| A content that changes back | A posting whose content goes A, B, then A again keeps B as its latest version, since A exists already; rare, and the next change corrects it | If it shows in a report | ADR-0004 |
| Words that are also names | `oracle` counts the Oracle Database skill in every posting of the company Oracle; aliases matched as written (`REST`, `Spark`) solve this for common words, not for brand names | Calibrating the dictionary | ADR-0010 |

## Open threads from delivery

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| A digest in several messages | Delivery is at least once per channel: when a later part fails, the next attempt sends every part again | If digests often outgrow one message | ADR-0016 addendum of 2026-10-02 |
| Events before V8 | Presence events start with the first run after the migration; runs 1–5 have none, which only matters to a report reading changes from before | If a report needs them: they are derivable from the journal | ADR-0005 addendum of 2026-10-02 |
| Close languages and other scripts | Czech and Slovak are often too close to tell and stay unknown. Cyrillic is read since package 9 — Russian, Ukrainian, Bulgarian, Serbian; Greek and Arabic script still name no language, and their places usually put them out of scope anyway | If such postings reach a report's matches | ADR-0018 addenda of 2026-10-02 and 2026-10-08 |
| The market gate's posting language | `market-gate.yml` asks for English postings, and the written language is now derived; nothing computes market slices yet | The market analytics | ADR-0017 |
| Stack skills beyond the JVM | The dictionary gained the other stacks' languages and main frameworks, enough to tell a stack apart; the market's skill frequencies will want many more | The market analytics | ADR-0010, ADR-0017 |
| Duplicates in the changes section | **Closed.** Most were not duplicates but a date that moved: hipo.ro stamps a page with the day it serves it. A read that only moves the date forward, or reorders places, is no change now, and a group's changes are its leading posting's | — | ADR-0016 addendum of 2026-10-05 |
| The gone threshold and hand-started runs | Three complete listings without a posting end it, whenever they happen; three runs in an hour can end a posting in an hour. Complete listings make that rare to be wrong | The schedule, which makes the count three working days | ADR-0005 |

## Open threads from the hidden Workday posting

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| A hidden posting keeps a listing partial | **Narrowed** (package 10): a hidden record that fits exactly one posting the board is known to hold no longer makes the listing partial; that posting is left as it was. A record that fits none — a posting hidden before it was ever seen, or a tenant whose bullet fields do not name it — still does, for as long as it stays | A board of that provider reading `partial_truncated` with "counted and not shown" in Coverage for a week of runs: the report's notes name such a board from its fifth run in a row (ADR-0022 addendum of 2026-11-11) | ADR-0022 addendum of 2026-10-13, ADR-0005 addendum of 2026-10-13 |

## Open threads from linking

Postponed with the owner's say on 5 October, as the next steps after linking; each is worth doing, and here is what is
known of it.

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Continuation links | **Closed** (package 8) for boards with complete listings | — | ADR-0004 addendum of 2026-10-05 (package 8) |
| Targeted checks of copies without a twin | **Closed** (package 8): a copy a report shows with no twin has its own page checked every three days at most | — | ADR-0005 and ADR-0026 |
| Following an aggregator's link | **Closed** (package 8): hosts no board declares are sources of their own, under their robots.txt | — | ADR-0026 |
| Undoing a wrong link | Only by deleting the `posting_link` row; the next linking regroups. The doubtful likeness — (Hybrid) at the employer, (Remote) on a remote board — is kept apart now by a rule: titles that name contradicting arrangements are not alike. A recorded "not one position" waits | The first wrong link that rule does not catch | ADR-0004 addenda of 2026-10-05 |
| A group's score | The vacancy's score is its leading posting's, so an arrangement filled from a copy decides the section but earns no bonus the profile gives for it | When a filled value visibly misranks a vacancy | ADR-0004 addendum of 2026-10-05, ADR-0010 |
| An aggregator's on-site | **Closed** (package 8): the title first, then the posting's or its page's description, then the board's field | — | ADR-0018 addendum of 2026-10-05 |

## Open threads from following links

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Pages without markup | A page that carries no schema.org markup gives only a check. Some hosts copies point to most — an ATS tenant's posting page, a job board's — have their own structure an adapter knows | When one host's unmarked pages are a visible share of "Needs a look": read them through that provider's page reader | ADR-0026 |
| Board proposals | The report lists the boards copies point to that are not configured; adding one is the owner's edit of the company list | Each report | ADR-0026 |
| Words that close a posting | The phrases that read a page as closed are a short list in English and Romanian, and need two checks in a row. A page that closes in other words keeps its copy until the window drops it | When copies of a host stay open after their postings closed | ADR-0026 |
| ING's ATS tenant | Disabled by the owner (6 October). Its search offers no country facet, only a facet of its offices, so the Workday reader refuses it as a board scoped to Romania; careers.ing.com and the requisitions its pages state already join peviitor.ro's copies to ING's postings | If careers.ing.com stops stating the requisitions, or misses postings the ATS has: then narrow the tenant by its offices | ADR-0022 addendum, ADR-0004 addendum of 2026-10-05 (package 8) |
| Words shared by languages | **Closed** (package 9): a shared word counts for each language, split between them; the share a language needs is 6%; Russian is read; a posting in English or Russian beside another language is set apart for neither | — | ADR-0018 addendum of 2026-10-08 |
| A remote region in the description | **Closed** (package 9): read beside words about the candidate or the role, narrowing a board's "Worldwide"; a contradiction asks for a look | — | ADR-0018 addendum of 2026-10-08 |
| A continuation on an incomplete board | Boards whose listing is never evidence cannot say a posting left, so they have no continuations; a copy published again there is a new copy | When such a copy reaches a digest as new | ADR-0004 addendum of 2026-10-05 (package 8) |

## Open threads from calibration

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Words that close a posting, and links by an identifier | Measured on 8 October and left as they are: two runs of checks gave 23 expired postings, 8 absent, 6 single redirects to a listing (a second in a row closes) and no page closed by its words; 17 copies are linked by an identifier their page states, none wrongly. Too few checks yet to tune the phrases | When copies of a host stay open after their postings closed, or a run of checks shows phrases that miss | ADR-0026 |
| A stack read from one skill excludes | The only stack a posting names is its stack, low confidence, and a profile excludes by it: a "Software Engineer" whose description names only Python is excluded. On the archive these were Python, Go and JavaScript roles, none a JVM one | The first JVM vacancy excluded by a stack read from one skill | ADR-0018 addendum of 2026-10-08 |
| The score that vouches for an unknown | `unknown-matches-from: 10` in both intents, chosen on run 10's archive: the CrowdStrike, Vodafone, UiPath and Adobe software engineers score 14 to 26, the civil and security engineers below 10 and now excluded by role | When a match by score turns out not to be the owner's kind of role, or a good one still asks for a look | ADR-0016 addendum of 2026-10-08 |
| Russian phrases that require a language | "Знание румынского обязательно" is not read as a requirement: Russian postings are few and an unread requirement excludes nothing | When a Russian posting requiring another language reaches the matches | ADR-0018 addendum of 2026-10-08 |
| The reach of a remote posting in other words | The cues are English and Russian; "remoto desde", "à distance depuis" and their like are not read, and their postings are mostly excluded by their language anyway | When such a posting reaches the remote matches | ADR-0018 addendum of 2026-10-08 |

## Open threads from unread pages and source fidelity

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Postings listed for runs and never described | **Closed** (package 10): the report names a board's unread pages with the number of its latest reads in a row that asked for each | — | ADR-0021 addendum of 2026-10-13 |
| A table of unread pages | The streak is read from the archive at report time and reaches thirty attempts back; nothing keeps the history past the archive's window, and nothing says a page stopped being listed | When a board's "Pages unread" stays above zero for reasons the package's three fixes do not cover | ADR-0021 addendum of 2026-10-13 |
| A posting published in two languages | One board lists a requisition once per language, so it is two postings of one board; the one outside the intents' languages fails their gate. A market slice counts it once, since the market gate fails the copy in another language; two copies both in the gate's languages would count twice | Such a pair in a slice, or a second language reaching a report | ADR-0021 addendum of 2026-10-13 |
| Labels of a language not seen yet | The labelled-pairs reader knows English, German and French; a page in another language describes no posting and is counted as unread | Such pages named under Coverage | ADR-0021 addendum of 2026-10-13 |
| A learned exclusion of paths | Excluded paths are declared per board by the owner; nothing proposes them | A second board whose unread pages are one family of addresses run after run: then propose the path in the report, still for the owner to declare | ADR-0021 addendum of 2026-10-13 |
| A board whose listing answers 404 | Amdaris' Greenhouse board answers 404 on both hosts since run 18 (19 October), and the company's jobs page lists nothing. It is kept active, since a board can be unpublished for a while: each run reads it `not found` and ends with errors, and its postings stay as last seen, a 404 being no evidence (invariant 3) | Still 404 after a week of runs: declare it `closed` with that verdict, and decide whether its postings' own pages are checked to end them (ADR-0005 rule 3) | ADR-0005, source-research.md |
| Himalayas beyond its first page | robots.txt closes the search's paging; one page a run, newest first, is read | A remote vacancy found on Himalayas that no report showed, or the robots.txt opening again | ADR-0024 addendum of 2026-10-19 |

## Open threads from a listing's end

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| A listing truncated run after run | **Closed** for Luxoft (11 November): a 404 past its last page ends its listing, unless the last page read links a later one. The report's notes name any board cut short in each of its last five runs | — | ADR-0022 addendum of 2026-11-11 |
| An end rule never seen live | Luxoft's old rule came from a probe, not from the archive. The other adapters that page a listing with no total were not audited against their archived ends; none reads truncated run after run today | A board named by the report's note | ADR-0022 addendum of 2026-11-11 |
| A rebuilt report carries no such note | The count is taken when a board is polled; a rebuild polls nothing | When a rebuild's report is read in place of a run's | ADR-0022 addendum of 2026-11-11 |

## Open threads from market slices

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| `significant_terms` | The comparison is the plain difference of shares with the five-point rule; what is characteristic of one period against another is not asked of the engine | A quarter of data against another: from January 2027 | ADR-0017 addendum of 2026-11-11 |
| Stock at a date | Only flow is computed; the document carries the life interval a stock filter needs | The web interface, or the first question a flow cannot answer | ADR-0017 |
| Comparing saved slices | Each run's slice is saved with its versions; nothing reads them back | The web interface | ADR-0017 addendum of 2026-11-11 |
| Skills in the title against skills in the text | A skill counts when the posting names it anywhere; `skills_in_title` is in the index and no slice uses it | A slice that reads as inflated by boilerplate lists | ADR-0017 addendum of 2026-11-11 |
| No comparison before 28 November | The period before starts earlier than the first run until the report of 28 November 2026, and until then no change is shown. `collected_from` in a saved slice says the same | The first report that compares: read its changes against what the runs showed | ADR-0017 addendum of 2026-11-16 |
| The market section after a rebuild | A rebuild's report computes the slice for today from the index it just wrote, as a run's does | — | ADR-0017 addendum of 2026-11-11 |

## Open threads from the search index

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| The health endpoint | The lag of the index in runs is in the log and in a run's report; nothing serves it, since runs are started by hand with no web server | The deployment | ADR-0007 addendum of 2026-11-11 |
| A sign-in for the search page | `/search` and `/api/search` show a profile's scores to whoever reaches them; the server listens on the loopback interface only | The deployment, or the web interface | ADR-0007 addendum of 2026-11-11 |
| The search controller has no test of its own | The index and the search are tested against a real engine; the mapping of request parameters to a query was checked by hand on the archive of run 33 | The web interface, which brings the web test setup | ADR-0007 addendum of 2026-11-11 |
| Words in other languages | The description is stemmed as English and as Russian; a Romanian or German posting is found by its plain words only | A search that misses a posting for its inflection | ADR-0007 addendum of 2026-11-11 |
| The index past a year of vacancies | Gone vacancies stay in the index, for stock slices and for search; it grows by about two thousand groups a month, 84 MB at 14,444 | When the index passes half a gigabyte: drop the description of vacancies gone for a year | ADR-0007 addendum of 2026-11-11 |
| A first pruning returns no disk | Removed rows free space inside the tables; `VACUUM FULL` by hand returns it to the disk once | The deployment's first import of an old database | ADR-0008 addendum of 2026-11-11 |

## Open threads from the text and the role of a posting

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| The architects | Solution, enterprise, security and cloud architects stay unknown in role and stack and ask for a look: 219 postings of the archive. Left so by the owner on 16 November | The owner saying such roles are, or are not, of interest | ADR-0018 addendum of 2026-11-16 |
| One number under two addresses | A sitemap posting is identified by its address. One board of many employers keeps the number of a posting and changes the words after it when the title changes, and lists both: 48 numbers held two active postings on 16 November, 98 postings, two pairs of them in run 35's report. Identity by the number changes what a posting is (ADR-0004) and would merge rows | A doubled row among the matches, or the owner asking for it; duplicates are accepted for now | ADR-0021 addendum of 2026-11-16 |
| Markup text with its tags taken out | Where a page of that board has no element holding its text whole, the properties of its markup are read, words of neighbouring list items run together | The board's postings reading "stack unknown" in numbers again | ADR-0021 addendum of 2026-11-16 |
| Postings read before the archive's window | A page is parsed again only while the archive holds it: thirty days. 601 active postings of that board were read earlier and keep the employer's introduction as their text. They are outside every intent's freshness and every slice's period | A search that misses such a posting by a word of its text | ADR-0021 addendum of 2026-11-16 |
| An unknown level in the market gate | A vacancy whose level nothing states passes the gate on trust and is not counted, while the report asks for no look at it. After package 12's rebuild of 16 November 45 of the 131 taken on trust state no level, 7 of them unknown in nothing else | The owner deciding whether an unknown level counts as certain | ADR-0017 addendum of 2026-11-11 |
| A rebuild interprets what it replays | Attributes under new rules are written for the postings a rebuild reads again, and the archive holds thirty days. On 16 November 475 active postings last seen before that window, on boards whose listing is never evidence of absence, had no attribute under the rules in force: all published before 17 October, so outside every intent's freshness, and counted out of scope as "not scored under the rules in force" | Such a posting found by a search with no role or stack, or a window of freshness longer than the archive's | ADR-0008 addendum of 2026-11-11 |
| A rebuild writes earlier versions again | A rebuild replays the archive's thirty days in order and compares each read with the version observed last. A page that changed within the window, or one a board stamps with the day it serves it, differs from that version when an earlier read is replayed, and is written as a version with the earlier date. The latest version is unaffected, being the one observed last. The two rebuilds of 16 November wrote 29 such versions on four boards and 36 on one | The versions of a posting growing rebuild after rebuild, or a report reading a replayed version as a change | ADR-0021 addendum of 2026-11-16 |
| A second board whose listing answers 404 | Kambi's board answered 404 for the first time in run 35, after 34 good reads. The rule of the first such board applies: kept active for a week of runs | Still 404 after a week of runs: declare it `closed` with that verdict, on the owner's say | ADR-0005, source-research.md |

## Open threads from a rebuild's duration

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Interpreting again without replaying | A change of rules alone needs no page parsed again, and a rebuild still replays the thirty days of the archive: about three minutes of its 3 minutes 40 seconds on 16 November, growing with the runs the window holds | A rebuild past ten minutes, or rules changed several times a day | ADR-0006 addendum of 2026-11-16 |
| Statements one by one | An interpretation is about twenty statements, each its own round trip: 12,497 postings took 462 seconds summed over the boards, four at once | The interpreting part of a board's line outgrowing its replay | ADR-0006 addendum of 2026-11-16 |
| The order of the out-of-scope counts | Two rebuilds of the same data write the rows of "out of scope" in different orders | A report compared with another line by line | ADR-0016 |
| Followed pages are replayed as before | `Following.replay` still interprets inside each replayed attempt: about fifty pages a run | The pages copies link to growing into the thousands | ADR-0026 |
| A followed host that fails run after run | One run's report names a host it could not process, and nothing counts how long that has gone on, as a truncated listing is counted | A host named in two reports in a row | ADR-0026 addendum of 2026-12-21 |

## Open threads from rate limits

| Open | What exactly | Picked up by | Recorded in |
|---|---|---|---|
| Accenture's tenant refusing at a slow pace | A 429 now holds the host back for 30 seconds and the board asks every ten; if the refusals came from something other than our pace, the board keeps reading `transient_error` and its postings stay as last seen | Still 429 in the first request of runs after the change: then archive the body of a 429 to learn who refuses, and put the board's frequency to the owner | ADR-0013 addendum of 2026-10-22 |
