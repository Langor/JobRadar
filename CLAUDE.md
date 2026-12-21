# Working on JobRadar

JobRadar pulls vacancies straight from company ATS endpoints and career sites, keeps their full
history, scores them against a profile with a visible breakdown, and turns the archive into
skill-frequency analytics. One modular monolith, one deployable.

**Status: the pipeline runs end to end, started by hand: boards selected by the intents' scope, collected through an
adapter for every configured provider, parsed from a compressed and bounded archive, recorded as postings with
presence and its events, interpreted, scored, the links of copies followed to their own pages and checked there, linked
across sources into vacancy groups, indexed whole into Elasticsearch and searchable, written as a Markdown report with
its HTML copy with a market slice, and delivered as a digest to Telegram with the report attached. Not built yet:
scheduled runs and the deployment (waiting for the VPS; the owner asks for it), email delivery, the web interface
beyond one search page.** Twenty-six decisions are recorded in
`docs/adr/`, with the data model, module boundaries and deferred work in `docs/design/`. Those files are
the specification. This file exists so a fresh session does not have to rediscover them.

## Read before touching

| Area | ADRs |
|---|---|
| Source adapters, providers, access policy, source registry | 0002, 0013, 0014, 0021, 0022, 0024, 0026 |
| Following a copy's link to its own page, targeted checks, followed hosts | 0026, 0005 and their addenda of 2026-10-05 |
| Runs, the report, attribute rules | 0006, 0016, 0018, and their addenda of 2026-10-01 and 2026-10-02 |
| Snapshot archive, re-parsing | 0003 |
| Vacancy identity, cross-source links, vacancy groups, continuation links | 0004 and its addenda of 2026-10-05, 0024 |
| Presence lifecycle, `GONE`, incomplete feeds | 0005 |
| Run orchestration, transactions, partial failure, a rebuild's replay | 0006 and its addendum of 2026-11-16 |
| Search index, projections, notification queue | 0007 and its addendum of 2026-11-11 |
| Market gate, slices, the report's Market section | 0017 and its addenda of 2026-11-11 and 2026-11-16 |
| Configuration files, their import, versioned rule sets | 0008, 0009, and `docs/design/configuration.md` |
| Scoring, exclusions, derived attributes | 0010, 0018 |
| Module boundaries and dependency rules | 0011 |
| Test strategy, fixtures | 0012 |
| People, intents, an intent's priority, subscriptions, delta, delivery | 0015, 0016, 0025, and the addenda of 2026-10-05 |
| The digest, the notification queue, Telegram | 0007, 0016, 0025, and their addenda of 2026-10-02 and 2026-10-05 |
| Platform versions, dependencies | 0019 |
| Deployment, memory budget | 0020 |
| Persistence, SQL, which package writes each table | 0023 |
| Redirects read back from the archive, a posting a listing withholds, excluded paths, unread pages by name | 0022, 0005, 0021 and their addenda of 2026-10-13 |

Also: `docs/design/data-model.md`, `docs/design/modules.md`, `docs/design/deferred.md`,
`docs/design/configuration.md`, and `docs/design/source-research.md` — which sources work, which do not, and the evidence for each. Check it
before probing any source by hand; it will usually have the answer already.

## Invariants that must not be quietly "simplified"

Each of these looks like an inconvenience and is in fact a decision. If one blocks you, extend or add
an ADR — do not deviate silently.

1. **Nothing reaches the network except `harvest.fetch`**, and delivery through the one class ADR-0025 names,
   `radar.notify.TelegramBotApi`. No HTTP client is constructed anywhere else.
2. **Adapters parse from a stored snapshot, never from the live response.** Re-parsing after a broken
   adapter is the normal path, not a special one.
3. **Absence is evidence only from a complete listing.** An error, a partial listing or a skipped fetch
   neither increments nor resets the missing counter.
4. **`unknown` never excludes.** Ambiguous derivation yields `unknown` plus a "needs review" flag.
5. **URL pre-filtering may only exclude**, never decide inclusion; anything unparseable is fetched.
6. **Status is not part of the score.** A score is a function of content version, profile version,
   dictionary version and attribute rules version — nothing else (ADR-0010 addendum of 2026-10-01).
7. **Manual annotations are never overwritten by recomputation.**
8. **Grouping never merges destructively.** All postings in a group are kept; the vacancy view is
   assembled from them.
9. **Time is an injected dependency.** Never call the clock statically inside a rule.
10. **Watermarks count runs, not timestamps** — concurrent per-source commits make timestamps lose rows.
11. **An adapter fails loudly.** Unrecognised structure is a parse error, never an empty listing.
12. **Match on word boundaries and derived attributes, never on substrings.** `java` is inside
    `JavaScript`, `scala` is inside `Scalable`.
13. **Never guess a slug, never bypass robots.txt, never add a headless browser.**
14. **Personal data lives only in the `person` schema.** Erasing a person must not touch market data.

## Conventions

- **Everything committed is in English:** code, comments, documents, UI, canonical skill names.
- Comments explain *why*, never *what*. Names come from the domain, not from technical jargon.
- **No new dependency without an ADR.** The platform provides retries and concurrency limits
  (ADR-0019); per-host limiting and host failure counting are deliberately hand-written.
- Tests never touch the network. Recorded fixtures live in `src/test/resources/fixtures/`, never in a
  directory called `data` — see the note at the bottom of `.gitignore`.
- Exceptions are handled explicitly; nothing is swallowed.
- **Persistence is hand-written SQL through `JdbcClient`** — no JPA, no Hibernate, no repository
  framework (ADR-0023). Each table has one writing package, listed in `docs/design/modules.md`; values are
  always named parameters; every statement has a test against a real Postgres.

## Build

Java 25 (Temurin), Maven through the wrapper (3.9.16), Docker. Versions and the evidence behind each: the
ADR-0019 addendum. On Windows outside Git Bash, use `mvnw.cmd` in place of `./mvnw`.

| Task | Command |
|---|---|
| Full verification, exactly what CI runs | `./mvnw verify` |
| Apply formatting before verifying | `./mvnw spotless:apply` |
| One test class | `./mvnw test -Dtest=ArchitectureRulesTest` |
| Start the local stack | `docker compose up -d --wait` |
| Stop it (`-v` also drops its data) | `docker compose down` |
| Run the application against the local stack | `./mvnw spring-boot:run` |
| Import the configuration | happens on start; `JOBRADAR_CONFIG_DIR` points at the private files |
| Poll the boards once, write the report, exit | `./mvnw spring-boot:run -Dspring-boot.run.arguments="--jobradar.scan.mode=run --spring.main.web-application-type=none"` |
| Rebuild the report from the archive, no network | the same with `--jobradar.scan.mode=rebuild` |
| Send the digests waiting in the queue | the same with `--jobradar.scan.mode=deliver` |
| Write the search index from the database | the same with `--jobradar.scan.mode=reindex` |
| Search | `./mvnw spring-boot:run`, then `http://127.0.0.1:8080/search` or `/api/search?q=…` |

`verify` is the whole gate, in this order: tests (unit, architecture, and Testcontainers against a
throwaway Postgres), then the Spotless check, Checkstyle and SpotBugs; compilation runs with
`-Xlint:all -Werror`. It needs Docker running and nothing else — tests never use the local stack.

Worth knowing before the first change:

- The local stack's Postgres listens on **5433**, not 5432, because a locally installed Postgres usually
  holds 5432. Elasticsearch is on 9200 without security, bound to 127.0.0.1: local use only. The application's own
  web server listens on 127.0.0.1 too unless `JOBRADAR_BIND_ADDRESS` is set.
- Formatting is palantir-java-format through Spotless, and `verify` fails on unformatted code. The
  formatter cannot wrap a text block chained into a call, so put such SQL in a local variable first, or
  Checkstyle's line limit fails instead.
- All three schemas have their tables (V2 `harvest`, V3 `radar`, V4 `person`, V5 refining `harvest`, V6
  shaping all three for the configuration import, V7 the first report, V8 the presence events, V9 one subscription per
  intent and channel, V10 the names a company goes by and the intent one yields to, V11 followed sources, stated
  identifiers and targeted checks, V12 the score from which an intent shows an unknown role or stack as a match, V13
  the paths a sitemap board excludes). Migrations go in
  `src/main/resources/db/migration/V<n>__<what>.sql`, with every table and every `REFERENCES`
  schema-qualified, or `ForeignKeyDirectionTest` fails.
- Database tests are annotated `@DatabaseTest` (`dev.jobradar.testing`) and add nothing that changes the
  context — no properties, no dynamic property sources — so all of them share one cached context and one
  Postgres. A test that needs other settings builds its objects by hand, as `FetcherHarness` does.
  `MarketRows`, `PersonRows` and `HarvestRows` insert the smallest valid row of each table.
- **A fetch refuses to run inside a database transaction** (ADR-0022 addendum of 2026-09-29): its intake
  commits on its own so a failed parse cannot roll the archive back. Tests that fetch are therefore not
  `@Transactional`; `HttpFetcherTest` removes the rows of its WireMock hosts after each test instead.
- **A 429 holds its host back** for every caller: by its `Retry-After`, or for `rate-limited-pause` (30 s) when it names
  none (ADR-0013 addendum of 2026-10-22, from Accenture's tenant refusing runs 19 to 21). A test that wants a 429 to
  stand at once sends `Retry-After: 3600`, past the longest the fetcher waits out.
- Transport tests use WireMock through `WireMockExtension` with `gzipDisabled(true)`, so compression is
  what the stub says, and never leave the loopback interface. WireMock serves `localhost` and `127.0.0.1`
  as two hosts, which is how cross-host redirects are tested.
- A refused statement aborts the test's transaction, so in a constraint test the refusal comes last.
  Assert it with `Constraints.assertViolates(name, …)`, which checks the constraint's name: a row that
  trips a NOT NULL on the way would otherwise pass a test meant for a CHECK.
- `ArchitectureRulesTest`, `SourceVocabularyTest`, `ForeignKeyDirectionTest` and `PackageLayoutTest` are
  ADR-0011 and invariants 1 and 9 in executable form, `TableWritersTest` is ADR-0023's one writer per
  table, and `TransactionDeclarationsTest` its declared transactions. When one fails, the change needs rethinking, not the test; the ADR-0011 addendum says what each
  of the first four guards. SQL that writes a table goes in the package modules.md names for it.
- The harvest root package holds `UserAgent`: `JobRadar/0.1 (personal job-search agent)`, with no contact
  and no link on purpose (ADR-0013 addendum). Do not add either.
- Provider names are matched as whole words after splitting camel case, so ordinary English words that
  are also provider names — lever, workable, workday — fail `SourceVocabularyTest` anywhere in `src/main`
  outside `radar.adapter`, comments included. Rephrase; do not weaken the scan.
- **The application imports its configuration on start** and stops if a file is missing or invalid:
  `companies.yml`, `scoring-profile.yml` and `intents.yml` from the working directory (or
  `JOBRADAR_CONFIG_DIR`), the skill dictionary, market gate and normalisation rules from `src/main/resources/rules/`.
  Start from
  the `*.example.yml` files in the root; the real ones are private and ignored. The test suite switches the
  import off in `src/test/resources/config/application.yaml`, one setting every test shares, and tests it by
  building `ConfigurationImport` with a temporary directory.
- **Transactions are declared with `@Transactional`** on the method that is the unit of work; a method that is
  only part of its caller's unit declares `propagation = MANDATORY`, as `CompanyImport.importFile` does
  (ADR-0023 addendum of 2026-09-30). Classes are not `final`, except where Checkstyle's `FinalClass` asks for
  it: all constructors private. Spring applies the annotation only to a call through the bean's proxy, so a
  call from inside the same class, or an object built with `new`, runs without a transaction — which is why
  `FetcherHarness` takes the context's `Intake`, and why a loop that commits once per item, such as the run's
  per-source commits, calls another component for each item. A checked exception commits unless `rollbackFor`
  names it. `TransactionDeclarationsTest` fails on a final class; a final, private or static transactional
  method; a checked exception missing from `rollbackFor`; and a final method in any proxied bean.
- A configuration property bound as a `Path` resolves as a Spring resource: in the running web application "."
  became Tomcat's temporary document root, while the test context, with no servlet container, got it right.
  Bind text and call `Path.of` on it.
- Inside one transaction an update keeps a row's `xmin`, so "this import changed no row" is asserted with
  `ctid`, which every update moves.
- SpotBugs reads a record's list field as exposed unless the constructor assigns it straight from
  `List.copyOf(...)`; a helper that returns an unmodifiable list is not enough for it.
- **Archived bodies are compressed** with zstd against a dictionary of their host (ADR-0003 addendum of
  2026-10-01): `convert_from(body, 'UTF8')` in psql shows noise. Read a body through `SnapshotStore.read`, which
  also checks its hash. Bodies past the thirty-day window are gone (`pruned_at`), and a re-parse skips their
  attempts. The same bytes arriving again write the body back, and a response whose body is gone offers no
  validators (ADR-0003 addendum of 2026-12-21): a row is shared by every page with those bytes, so it may be pruned
  and then received again.
- zstd-jni loads a native library: the application and Surefire run with `--enable-native-access=ALL-UNNAMED`, and
  anything else that starts the JVM needs it too.
- **Adapters are tested without HTTP** from fixtures in `src/test/resources/fixtures/<provider>/`, exported from the
  archive, trimmed and scrubbed; `Archived` (test sources, `radar.adapter`) builds the exchanges a parse reads. A
  test that fetches, as `SourceScanTest` does, cannot be transactional and removes the rows of its WireMock host
  afterwards, radar rows included.
- Provider names are banned outside `radar.adapter` in comments too: say "an ATS" rather than naming one.
- SpotBugs reads some of the application's own types as mutable from method names such as `record`, `write`, `add` or
  anything starting with `clear` (a private `clearly` did it once),
  and flags every component handed one; `config/spotbugs/exclude.xml` names those types, since its filter cannot
  match a pattern of them. A JSON mapper is held as an `ObjectWriter` or `ObjectReader`, never as the mapper.
- `radar.interpretation` takes content and posting ids as numbers: typed ids of `radar.posting` there close a
  package cycle through `radar.company` (ADR-0011 addendum of 2026-10-01).
- **A rebuild interprets a board's postings once, after its last replayed attempt** (ADR-0006 addendum of
  2026-11-16): `SourceScan.replay` records each archived attempt and collects the postings it showed, then
  `SourceInterpretation.understand` derives each from its latest content in one commit. Interpreting inside every
  replayed attempt derived the same content eleven times and made a rebuild take 23 minutes; it takes under four. A
  board's line carries the seconds of each part. No test exercised a replay before `SourceScanTest`'s.
- **A row mapper never runs a query.** The outer query holds its connection while rows are mapped, so a lookup inside
  the mapper asks for a second one; boards working side by side then hold the whole pool and wait on each other. Read
  the row into a record, then look up (as `SnapshotStore.read` does). At most four interpretation commits run at once
  (`jobradar.scan.interpretations-at-once`), since under new rules one board's commit outlasts the pool's timeout.
- `ResultSet.wasNull` speaks of the column read last: read a nullable column into a local on its own line before the
  other getters, never inside a constructor call's argument list.
- **The attribute rules' version includes the dictionary's hash**: they read the stack from its skills, and attributes
  are stored once per content version and rules version. Any dictionary edit derives every attribute again.
- **The Telegram token comes only from `JOBRADAR_TELEGRAM_BOT_TOKEN`.** It sits in the request path, so a failure never
  reports the address or an exception's own message, only its kind; the path is concatenated, since `URI.resolve`
  reads the token's colon as a scheme. Delivery is tested against WireMock (`DigestQueueTest`, `TelegramBotApiTest`).
- **A run delivers, a rebuild never does.** `run` queues each subscription's digest after the report and sends it;
  `deliver` sends what waits; a digest not delivered ends the process with status 1 and stays queued. The digest places
  vacancies through `radar.report.Findings`, the report's own rules, so the two cannot disagree (ADR-0016).
- Some boards send UTF-8 that was once read as Latin-1 ("telecomunicaÈii"); `Mojibake.repaired` restores text that
  reads back as UTF-8 whole and leaves anything else alone.
- **A sitemap board counts the posting pages it could not read** (ADR-0021 addendum of 2026-10-08): the listing carries
  `UnreadPages`, each page that described no posting with its reason, the page's address taken out so alike failures
  share one. A run logs a warning per board, Coverage shows the outcome and a "Pages unread" column, and the report's
  notes count the boards read only in part. A board still fails only when no page reads, and then names the first page
  and its reason. A count above zero is a partial failure to look into: on Erste it hid 45 unread pages for weeks.
- **The report names the unread pages** (ADR-0021 addendum of 2026-10-13): folded under Coverage, each address with
  its reason and "Runs in a row", the number of the board's latest reads in a row that asked for it, read from
  `harvest.fetch_page` through `AttemptArchive.askedInARow`. Above one, the page has described no posting in any of
  them: a page that reads is asked for again only when its `lastmod` moves. A posting never described has no row in
  `radar.posting`, so this list is the only place it is named. A page that answered with no body is named too, by its
  status, except a 404 or 410, which says the posting is gone; such pages never fail a board.
- **A redirect is paired only with the page it leads to** (ADR-0022 addendum of 2026-10-13): `RecordedPage.leadsTo`,
  on the address `RedirectTarget` computes, which the fetcher follows redirects with too. A redirect that was not
  followed is the last page of its request; before, it took the next request's answer, and seven postings of one board
  were described by other postings' pages for eleven runs with nothing failing. `RedirectTarget` changes only a
  `Location` a URI refuses: the archive holds the addresses already asked, and encoding those would stop every old
  redirect pairing. Where it must encode one byte of raw UTF-8 it encodes them all: half a letter answers 400.
- **A listing may withhold postings** (`Listing.completeButFor`, `radar.adapter.Withheld`): one ATS counts a posting
  it does not show. `SourceInterpretation.named` tells each by the one posting of the board whose identifier ends as
  the record says; then the listing is evidence for the others and `Presence` leaves the withheld one exactly as it
  was. A record that fits none or two keeps the listing partial. Never read a requisition number into such a record:
  what its fields hold is each tenant's choice, and the match is a test against identifiers already recorded.
- **A sitemap board's `excluded-paths`** (V13, `Board.excludes`) are path prefixes the owner declared to hold no
  postings; an address under one is neither read, listed, nor counted as unread. Declared, never learned: a rule that
  stopped asking for pages that never read would have hidden the Erste fault too.
- **The labelled-pairs reader knows the labels of English, German and French** and tells the language by the label of
  the request's number; a date is read in that language's order (`Dates.parseDayFirst`, `parseMonthFirst`), since
  nothing in `9/4/26` says which is the month. A page in a language it does not know is counted as unread.
- **Himalayas is read one page a run, the newest first** (ADR-0024 addendum of 2026-10-19): its robots.txt closes every
  `/jobs` address carrying `page=`. `PagedJsonAdapter.pagesReadable` says how many pages a source allows, and a listing
  that read them all short of its total is `partial_structural`, not truncated; `archivedPages` names the addresses a
  page was asked under before, so older attempts still read back. Never page it another way.
- **A listing that states no total ends as the archive shows it ending** (ADR-0022 addendum of 2026-11-11): Luxoft answers
  404 past its last page, and read as an error that kept the listing truncated for thirty-one runs, so no posting of
  the board ever went. The 404 ends the listing unless the last page read links a later one; a 5xx, a 429 or a page
  never asked ends nothing. Write an end rule from an archived end, never from a probe. A board's outcome counts the
  runs in a row its listing was cut short (`FetchAttempts.truncatedInARow`), and the report's notes name a board from
  the fifth: such a note is a fault to look into, not a host's bad day.
- **A robots.txt that could not be read is no block** (ADR-0013 addendum of 2026-10-22): the host's last answer, a file or
  that it has none, stands through a failed read; a host never heard from is closed for an hour, and the attempt reads
  `transient_error` with `robots_state` untouched. Run 21 showed Deutsche Bank "blocked" when its robots.txt was a 404.
- The microdata reader takes a property repeated with the same value as one value: some pages render the title once
  for the desktop layout and once for the mobile one, and as two values it read as no title at all.
- The reports directory keeps the latest fourteen reports (`jobradar.report.keep`); retention touches only files named
  the way `Reports` names them.
- **One position in several sources is one vacancy group** (ADR-0004 addendum of 2026-10-05). `radar.posting.Linking`
  runs once every board of a run or rebuild is read: it writes each posting's similarity key under
  `rules/normalisation.yml`, records `cross_source` links — by an address that holds another board's identifier, or by a
  likeness only where each of two boards has exactly one posting with the key — and regroups. A link is a fact that
  outlives rule changes; a group never holds two postings of one board. The decisions are in `CrossSourceLinks`, which
  is pure and tested without a database. Employer names match whole, without legal forms, against a company's name and
  its `also-known-as`, never by a word of them.
- **The report and the digest read vacancies, not postings.** `ReportData` assembles each group in `VacancyGroups`: the
  employer's own posting leads and gives the score; a copy may fill an unknown arrangement, place, employment type or
  role family, never a level, a stack or a language, and an aggregator's "on-site" fills nothing, being its default. A
  digest notification keyed by one posting blocks every other posting of the vacancy for that subscription.
- **A read that only moves a posting's date forward, or reorders its places, adds no content version**; the comparison
  with the latest version is in the insert itself, and the stored fingerprints are as they were. A posting is dated by
  the earliest date any version stated: some boards stamp each page with the day they serve it.
- An intent's `yields-to` leaves the vacancies in the other intent's cities, unless stated remote, to that intent; it is
  placement (`IntentReport.place`), so the report and the digest agree.
- `yield` is a restricted identifier in Java: a method or variable of that name does not compile.
- **Copies are followed to their own pages after the boards** (ADR-0026): `radar.scan.Following` picks the copies a
  report shows with no twin on listings that are never evidence, reads each host as a source `page:<host>`
  (`harvest.source.origin = followed`) under its robots.txt, and `FollowedHost` commits each host. Never follow from
  inside a board's attempt: the fetcher records a robots verdict on the context's source. A host that throws is that
  host's outcome, named in the report (ADR-0026 addendum of 2026-12-21); keep all of its work inside that catch. A page describes a copy only
  when the copy has no description of its own or has one a page gave it; peviitor.ro's entries are provisional for that.
  Every read is a row of `radar.posting_check`; a copy a check ended does not come back by an incomplete listing.
- **An identifier a page states is the posting's, not its content's**: `PostingField.IDENTIFIER` is taken out of the
  draft into `radar.posting.stated_identifier`, so its arrival never makes a version. Linking matches it whole, ten
  characters at least, one posting per board.
- **The arrangement's precedence is data** (`work-arrangements.precedence` in `attributes.yml`): title, field,
  description on an employer's board, and on a board of many employers whose field says anything but its default;
  title, description, field where it says the default, "on-site". `not-arrangements` lists phrases such as "hybrid
  cloud" that are read as if absent.
- **The report is written twice**, Markdown and its HTML (commonmark-java), and both go to Telegram as documents after a
  digest with vacancies. The HTML passes only the report's own tags (`<details>`, `<summary>`, anchors); a board's
  markup in a title is text. Keep the report's raw HTML to those tags, or extend `HtmlReport.OWN_MARKUP`.
- **The digest is the matches**: vacancies that need a look stay in the report and are not queued.
- **A high score vouches for an unknown role or stack** (ADR-0016 addendum of 2026-10-08): from the intent's
  `unknown-matches-from` such a vacancy is a match marked "*stack ?*", below it a look. An unknown level asks for no look
  at all. Where a vacancy is — country, remote reach, and for a remote-only intent the arrangement — always asks for one.
- **Written-in counts a word shared by several languages for each, split between them** (`written-in` in
  `attributes.yml`); Russian is read beside Ukrainian, Bulgarian and Serbian. A text partly in English or Russian,
  counted by the words only they use, is written in neither alone. Judge any change by the owner's measure: an English or
  Russian posting not read as such, or another read as one of them, is the error; mirror the rule in a script over the
  archive and compare versions with SQL before committing.
- **A remote reach is read from a description only beside words about the candidate or the role**
  (`remote-scope-cues`): never a bare "based in", never in a sentence about who may not apply, never in brackets. Every
  narrowing in a rebuild is worth reading: a false one removes a good remote vacancy from the intent.
- PowerShell `Replace` on a Java file must replace whole comment paragraphs: replacing part of a Javadoc line has joined
  lines past Checkstyle's limit more than once.
- **Two layers of versioned results are kept** (ADR-0008 addendum of 2026-11-11): after a run or a rebuild links,
  `RetiredLayers` removes the attributes, skill mentions and scores that are neither under the versions in force nor
  under the ones before them. To compare rules, compare the two layers before the next change makes a third.
- **The search index is written whole by every pass** (ADR-0007 addendum of 2026-11-11): `SearchIndex.fill` writes
  every vacancy `radar.report.Catalogue` assembles and removes what it did not write; the watermark only says how far
  behind an engine that was down has left it. The engine being down fails nothing but `reindex`. The mapping is
  strict and versioned by `SearchIndex.MAPPING_VERSION`: change the mapping file and the constant together.
- **Search tests start their own engine** through `SearchEngine` (test sources) and build `SearchIndex` and
  `VacancySearch` by hand around its client; the shared context never connects to one. They are transactional: the
  index reads the test's uncommitted rows on the test's connection.
- **The market gate judges; a slice counts the certain** (ADR-0017 addendum of 2026-11-11): `MarketGate.judge` lets
  an unknown pass and names it, and `gate.certain` in the index is a pass with nothing unknown.
- **The report's Market section is the flow of thirty days over the certain vacancies** (ADR-0017 addendum of
  2026-11-11): `MarketSlices` asks `MarketIndex`, which `radar.search.IndexCounts` answers with aggregations, and
  saves each slice to `radar.market_snapshot`. A change is shown only when both periods hold twenty vacancies, and
  below five points it reads "noise". The section is computed only when the run wrote the index; never show a
  slice from an index the run did not write.
- **A period that starts before collection did is compared with nothing** (ADR-0017 addendum of 2026-11-16): of its
  first days the archive holds only what was still open at the first run. `MarketSlices.slice` then shows no change,
  the report says why and names the day the comparison returns, and where collection began is asked of the index
  (`MarketIndex.collectedSince`), never written into a rule.
- **A marked-up posting's text is read where the page states it** (ADR-0021 addendum of 2026-11-16):
  `JobPostingMarkup` reads `responsibilities`, `qualifications` and `skills` after the description, each piece of
  text once, compared by letters and digits; and where a page holds its text whole in `#anunt-content`, that element
  stands in the markup's place, since that board's markup runs the words of neighbouring list items together. One
  board's postings were interpreted from the employer's introduction for six weeks with nothing failing: when a
  board's postings read "stack unknown" in numbers, look at what its descriptions hold before touching a rule.
- **A word of a role family outranks a software title, and a stack too in every family but `other`**, so a new word
  is a role's noun, "stress engineer", never the name of a field, and it is tried on every title of the archive
  before it is written (ADR-0018 addendum of 2026-11-16): mirror the rule in a script, read every posting the word
  moves out of a known family, drop the word that moves a backend role. The architects stay unknown by the owner's
  decision.
- **A language the title names outranks a word of `other`** (`language-outranks` in `attributes.yml`, the owner's
  decision of 2026-11-16): "Senior SAP CAP Java Developer" is a backend role on the JVM, not `other` by "SAP". Only a
  language family counts, never a frontend stack alone or the stack `other`, and the other families keep their
  place: a "Data Engineer (Java)" is data.
- **Two Serbian boards are read whole** (ADR-0024 addendum of 2026-11-25): Joberty through the JSON its own site calls,
  which states no publication date — its vacancies are dated by the run that first listed them, derived in the report
  from `Providers.Traits.datedByFirstReading` and never stored, a stated date in the group winning (ADR-0016 addendum
  of the same day) — and HelloWorld's remote search, whose posting text is in `#fastedit_html_oglas`. A
  HelloWorld remote card placed "Inostranstvo" is open to anyone, any other to Serbia. The remote intent is open to
  Serbia too, with two points for a vacancy placed in Serbia (a profile term's `country`, not `remote-scope`, which a
  posting open to all of Europe lists Serbia in) — never by its board.
  "Hello world" is a provider name to `SourceVocabularyTest`, so it stays out of `src/main` beyond `radar.adapter`.
- Reading an archived body outside the application: the database container has `zstd`; decompress with the host's
  dictionary (`harvest.snapshot_dictionary`) through `docker exec`. The machine's Python has no zstd module.
- A test must not assert that a committed rule file is *newly* registered: a test that fetches cannot roll back and
  leaves it registered, so such an assertion passes or fails by the order of the classes, which differs on CI.
- Open threads left by earlier work, each with the condition that brings it back, are at the end of
  `docs/design/deferred.md`. Check them before starting a package that touches the same area.

## Schema conventions

Set by `V2__harvest.sql`, extended by V3 and V4. Further migrations follow them unless an ADR says
otherwise.

- Keys are `bigint GENERATED ALWAYS AS IDENTITY`; Java refers to them through typed id records such as
  `RunId`, `SourceId` and `SnapshotId`.
- Enumerations are `text` with a `CHECK` constraint and lower-snake-case values, because a Postgres enum
  type cannot lose a value without being recreated. Where a Java enum mirrors one, a test inserts every
  constant, so the two cannot drift: see `FetchErrorKind` in `SchemaMigrationTest`.
- Timestamps are `timestamptz` with no `DEFAULT now()`: time comes from the injected `Clock` (invariant 9).
- Every table and every `REFERENCES` is schema-qualified, and foreign keys point `person` → `radar` →
  `harvest`, never back.
- An invariant the database can hold is a named `CHECK` constraint rather than a habit of the code that
  writes the rows; `snapshot_is_addressed_by_its_body` is the model to copy.
- Postgres does not index foreign keys by itself. Index the ones that queries follow.
- A reference to `radar.rule_set_version` carries the kind it expects as a stored constant
  (`dictionary_kind text NOT NULL GENERATED ALWAYS AS ('dictionary') STORED`) and a foreign key over both
  columns to `(id, kind)`. `RadarSchemaTest` fails on a plain single-column reference, and it counts the
  references, so a new one updates that count.
- Cascades stay inside `person`, where erasure is one `DELETE` of a person row (invariant 14). A new
  `person` table also needs its owner query in `PersonErasureTest`, which fails until it has one.
- A person is found by `person.person.key`, never by an email address or another way to reach or sign in
  them (ADR-0015 addendum). A board may have no company: a board of many employers (ADR-0024).
- City, country, remote scope and language requirement are multi-valued attributes: every value is effective at
  once, and the one-effective-value index leaves them out. A new multi-valued attribute joins that list in the
  index and in `Interpretation.Attribute.multiValued`.
- The closed attribute vocabularies — seniority, employment type, work arrangement, role family, role stack —
  are mirrored by enums in `radar.interpretation`, and `Constraints.CLOSED_VOCABULARIES` is built from those
  enums, so a constant the schema does not know fails the schema tests.

## Never commit

The real company list, the real scoring profile, anything containing a CV or personal details, the
Python prototype in `reference/`, collected data, generated reports, database dumps. `.gitignore`
covers these; if you add a new category of local artefact, add it there too and verify with
`git status --ignored`.

## Repository

Branch `main`, remote `git@github.com:Langor/JobRadar.git`, private during development and intended to
become public. Commit messages and PR descriptions are in English.
