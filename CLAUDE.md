# Working on JobRadar

JobRadar pulls vacancies straight from company ATS endpoints and career sites, keeps their full
history, scores them against a profile with a visible breakdown, and turns the archive into
skill-frequency analytics. One modular monolith, one deployable.

**Status: the design is done; the full schema and the harvest intake path — fetch, robots.txt, host
limits, archive, runs — exist; nothing in `radar` has code yet.** Twenty-three decisions are recorded in
`docs/adr/`, with the data model, module boundaries and deferred work in `docs/design/`. Those files are
the specification. This file exists so a fresh session does not have to rediscover them.

## Read before touching

| Area | ADRs |
|---|---|
| Source adapters, providers, access policy, source registry | 0002, 0013, 0014, 0021, 0022 |
| Snapshot archive, re-parsing | 0003 |
| Vacancy identity, grouping, continuation links | 0004 |
| Presence lifecycle, `GONE`, incomplete feeds | 0005 |
| Run orchestration, transactions, partial failure | 0006 |
| Search index, projections, notification queue | 0007, 0017 |
| Configuration, versioned rule sets | 0008, 0009 |
| Scoring, exclusions, derived attributes | 0010, 0018 |
| Module boundaries and dependency rules | 0011 |
| Test strategy, fixtures | 0012 |
| People, intents, subscriptions, delta, delivery | 0015, 0016 |
| Platform versions, dependencies | 0019 |
| Deployment, memory budget | 0020 |
| Persistence, SQL, which package writes each table | 0023 |

Also: `docs/design/data-model.md`, `docs/design/modules.md`, `docs/design/deferred.md`, and
`docs/design/source-research.md` — which sources work, which do not, and the evidence for each. Check it
before probing any source by hand; it will usually have the answer already.

## Invariants that must not be quietly "simplified"

Each of these looks like an inconvenience and is in fact a decision. If one blocks you, extend or add
an ADR — do not deviate silently.

1. **Nothing reaches the network except `harvest.fetch`.** No HTTP client is constructed anywhere else.
2. **Adapters parse from a stored snapshot, never from the live response.** Re-parsing after a broken
   adapter is the normal path, not a special one.
3. **Absence is evidence only from a complete listing.** An error, a partial listing or a skipped fetch
   neither increments nor resets the missing counter.
4. **`unknown` never excludes.** Ambiguous derivation yields `unknown` plus a "needs review" flag.
5. **URL pre-filtering may only exclude**, never decide inclusion; anything unparseable is fetched.
6. **Status is not part of the score.** A score is a function of content version, profile version and
   dictionary version — nothing else.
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

`verify` is the whole gate, in this order: tests (unit, architecture, and Testcontainers against a
throwaway Postgres), then the Spotless check, Checkstyle and SpotBugs; compilation runs with
`-Xlint:all -Werror`. It needs Docker running and nothing else — tests never use the local stack.

Worth knowing before the first change:

- The local stack's Postgres listens on **5433**, not 5432, because a locally installed Postgres usually
  holds 5432. Elasticsearch is on 9200 without security, bound to 127.0.0.1: local use only.
- Formatting is palantir-java-format through Spotless, and `verify` fails on unformatted code. The
  formatter cannot wrap a text block chained into a call, so put such SQL in a local variable first, or
  Checkstyle's line limit fails instead.
- All three schemas have their tables (V2 `harvest`, V3 `radar`, V4 `person`, V5 refining `harvest`); only
  `harvest` has Java that reads and writes them. Migrations go in
  `src/main/resources/db/migration/V<n>__<what>.sql`, with every table and every `REFERENCES`
  schema-qualified, or `ForeignKeyDirectionTest` fails.
- Database tests are annotated `@DatabaseTest` (`dev.jobradar.testing`) and add nothing that changes the
  context — no properties, no dynamic property sources — so all of them share one cached context and one
  Postgres. A test that needs other settings builds its objects by hand, as `FetcherHarness` does.
  `MarketRows`, `PersonRows` and `HarvestRows` insert the smallest valid row of each table.
- **A fetch refuses to run inside a database transaction** (ADR-0022 addendum of 2026-09-29): its intake
  commits on its own so a failed parse cannot roll the archive back. Tests that fetch are therefore not
  `@Transactional`; `HttpFetcherTest` removes the rows of its WireMock hosts after each test instead.
- Transport tests use WireMock through `WireMockExtension` with `gzipDisabled(true)`, so compression is
  what the stub says, and never leave the loopback interface. WireMock serves `localhost` and `127.0.0.1`
  as two hosts, which is how cross-host redirects are tested.
- A refused statement aborts the test's transaction, so in a constraint test the refusal comes last.
  Assert it with `Constraints.assertViolates(name, …)`, which checks the constraint's name: a row that
  trips a NOT NULL on the way would otherwise pass a test meant for a CHECK.
- `ArchitectureRulesTest`, `SourceVocabularyTest`, `ForeignKeyDirectionTest` and `PackageLayoutTest` are
  ADR-0011 and invariants 1 and 9 in executable form, and `TableWritersTest` is ADR-0023's one writer per
  table. When one fails, the change needs rethinking, not the test; the ADR-0011 addendum says what each
  of the first four guards. SQL that writes a table goes in the package modules.md names for it.
- The harvest root package holds `UserAgent`: `JobRadar/0.1 (personal job-search agent)`, with no contact
  and no link on purpose (ADR-0013 addendum). Do not add either.
- Provider names are matched as whole words after splitting camel case, so ordinary English words that
  are also provider names — lever, workable, workday — fail `SourceVocabularyTest` anywhere in `src/main`
  outside `radar.adapter`, comments included. Rephrase; do not weaken the scan.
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

## Never commit

The real company list, the real scoring profile, anything containing a CV or personal details, the
Python prototype in `reference/`, collected data, generated reports, database dumps. `.gitignore`
covers these; if you add a new category of local artefact, add it there too and verify with
`git status --ignored`.

## Repository

Branch `main`, remote `git@github.com:Langor/JobRadar.git`, private during development and intended to
become public. Commit messages and PR descriptions are in English.
