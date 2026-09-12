# Working on JobRadar

JobRadar pulls vacancies straight from company ATS endpoints and career sites, keeps their full
history, scores them against a profile with a visible breakdown, and turns the archive into
skill-frequency analytics. One modular monolith, one deployable.

**Status: the design is done and the code is not started.** Twenty-one decisions are recorded in
`docs/adr/`, with the data model, module boundaries and deferred work in `docs/design/`. Those files
are the specification. This file exists so a fresh session does not have to rediscover them.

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

## Build

No build exists yet. The first implementation session creates it: Maven, Java 25, Spring Boot 4.1,
PostgreSQL with Flyway, Elasticsearch 9 via the official Java client, Thymeleaf with HTMX,
Testcontainers and WireMock. When it exists, document the real commands here — at minimum how to run
the full verification and how to start the local stack.

## Never commit

The real company list, the real scoring profile, anything containing a CV or personal details, the
Python prototype in `reference/`, collected data, generated reports, database dumps. `.gitignore`
covers these; if you add a new category of local artefact, add it there too and verify with
`git status --ignored`.

## Repository

Branch `main`, remote `git@github.com:Langor/JobRadar.git`, private during development and intended to
become public. Commit messages and PR descriptions are in English.
