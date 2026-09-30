# Configuration

Where to look is data; how to interpret is versioned rules (ADR-0009). Both arrive as files, imported when the
application starts. This page says where the files are, what they hold and what the import does with them.

## The files

| File | Where | In git | Holds | Becomes |
|---|---|---|---|---|
| `rules/skill-dictionary.yml` | classpath, `src/main/resources` | yes | canonical skills, aliases, parents, categories | a `dictionary` rule set version |
| `rules/market-gate.yml` | classpath | yes | which vacancies a market slice counts | a `market_gate` rule set version |
| `rules/attributes.yml` | classpath | yes | the words and provider values each derived attribute is read from: places, regions, levels, role families and stacks, work arrangements, employment types, languages | an `attribute_precedence` rule set version, registered when a run starts |
| `scoring-profile.yml` | the configuration directory | **no** | named scoring profiles | one `scoring_profile` version per profile |
| `companies.yml` | the configuration directory | **no** | companies, boards and their scope, boards of many employers, sources examined | `radar.company`, `radar.board`, `radar.board_scope`, `harvest.source` |
| `intents.yml` | the configuration directory | **no** | the owner and their intents | `person.person`, `person.intent` |

The three private files have anonymised examples in the repository root — `companies.example.yml`,
`scoring-profile.example.yml`, `intents.example.yml` — which a test imports, so they cannot fall behind the format.
Copy them to the configuration directory under the names without `.example` and edit. `.gitignore` keeps the real
ones out; check with `git status --ignored` before a commit.

**The configuration directory** is `jobradar.configuration.dir`, from `JOBRADAR_CONFIG_DIR`, and the working
directory by default, so `./mvnw spring-boot:run` from the repository root finds files placed there. In production
the directory is mounted read-only into the container and the variable points at it. A missing file stops the
start with the path it looked for and the example to start from. `jobradar.configuration.import-on-startup=false`
switches the import off; the test suite does this in `src/test/resources/config/application.yaml`.

## Format

- Keys are kebab-case and exact: `careers-url`, not `careersUrl`. An unknown key is an error, not a silent no-op.
- Values of a closed vocabulary are spelled as stored: `ats_feed`, `blocked_by_robots`, `fixed_term`, `by_scope`.
- Lists whose order means nothing are sets: they are sorted and deduplicated before anything is compared or hashed.
- Countries are ISO 3166 alpha-2 (`RO`), languages ISO 639-1 (`en`), keys lower kebab case.

The records each file is read into are the reference: `SkillDictionary`, `MarketGate`, `ScoringProfileFile`,
`CompanyFile` and `IntentFile`. Each refuses inconsistent content when constructed, in its own words.

### companies.yml

```yaml
defaults: { politeness: { delay-ms: 3000, max-concurrency: 1 } }
companies:
  - key: example-bank            # identity; the name may change, the key never does
    name: Example Bank
    country: RO
    careers-url: https://careers.example.org
    sector: bank
    flags: [bank-screening]      # informational, no weight in any score
    careers: open                # closed: the company has no careers page any more
    boards:
      - key: sitemap:careers.example.org
        kind: sitemap            # ats_feed, schema_org, rss, embedded_json, css, sitemap
        provider: labelled-pairs # the reader, if not the generic one of the kind; required for ats_feed
        slug: examplebank        # required for ats_feed; from a pointer, never guessed
        url: https://careers.example.org/sitemap.xml
        scope: {}                # required: {} covers everything; countries, work-arrangements, role-families, languages
        state: active            # active (default), candidate, disabled, blocked_by_robots, closed
        verdict: ...             # why it is not polled; required for candidate and blocked_by_robots
        complete: false          # only ever lowers what the kind of listing allows
        politeness: { delay-ms: 5000, max-concurrency: 1 }
        terms: ...               # an obligation of the source's terms, such as a followed backlink
        evidence: ...            # the pointer the board rests on
    sources:                     # addresses examined with no known way to read them
      - { key: site:cariere.example.org, url: https://cariere.example.org, state: candidate, verdict: ... }
boards: []                       # boards of many employers, with no company (ADR-0024)
sources: []                      # sources of no company
```

A **board** is a source whose listing the design knows how to read. It may be `active` only if the adapters'
catalogue (`Providers`, implemented in `radar.adapter`) knows its provider, or its kind has a generic reader; an
unknown one must be a `candidate` with a verdict. A **source** without a board is an address that was examined and
could not be read — blocked, or its listing not found — kept with its verdict so it stays visible (ADR-0014).

### scoring-profile.yml

Each profile has a gate (role stacks), exclusions (seniority below, role families, role stacks, required
languages), core skills with points, adjacent skills with points and a cap, and bonuses and penalties. A term tests
exactly one of `skill`, `skill-category`, `city`, `seniority`, `employment-type`, `work-arrangement`, `role-family`
and `remote-scope`. Skills and categories must exist in the dictionary. Unknown is never named: a vacancy with an
unknown attribute is kept and flagged (invariant 4), and status is never scored (invariant 6).

### intents.yml

A person, by a key they choose, and their intents: name, the profile they rank by, freshness in days, how they
select boards, and criteria — countries, cities, work arrangements, countries a remote vacancy must be open to,
employment types, role families, languages. No email: an address to deliver to is a delivery channel, added when
mail is sent (ADR-0015 addendum).

## What the import does

1. **Read and check everything before writing anything.** Each file is read into its records, and then checked
   against the others: profiles against the dictionary, intents against the profiles, boards against the adapters'
   catalogue and against the boards already stored. Every problem is reported together, as file, line, column,
   the path of the entry, and the reason:

   ```
   companies.yml, line 22, column 15, at companies[0].boards[0].kind: Cannot deserialize value ... "sitemaps"
   scoring-profile.yml, line 27, column 67, at profiles[0].bonuses[1]: Term kotlin-asked tests exactly one of ...
   intents.yml: intent remote-europe ranks by profile remote-anywhere, which the scoring profile file does not define
   ```

   Reading stops at the first error inside one file, so a file with several mistakes shows them one start at a
   time; the checks across files all show at once.
2. **Write in one transaction, in the order references run:** rule sets, then companies, then intents. A
   configuration is applied whole or not at all, and the imports refuse to run outside a transaction.
3. **Insert and update by key; never delete.** A company, board or intent missing from the file stays in the
   database and is listed in a warning, because silently dropping history is worse than a stale row. Switch a
   board off with `state: disabled`.
4. **Change nothing when nothing changed.** Every statement writes only a row that differs, so a second start on
   the same files changes no row, and says so in the log.

### Rules that look like inconveniences

- **A board's kind, provider and slug are its identity**, and a board does not move between companies. Changing
  them under the same key is refused: the new tenant is a new board with a new key, and the old one is disabled.
- **Completeness only goes down.** The default comes from how a listing is built (ADR-0013 addendum); `complete:
  false` declares a board less complete, and claiming more is refused.
- **Scope is a history.** A changed scope applies to the runs after the last run so far, and corrects the latest
  row in place if no run has read it yet (ADR-0014 addendum). `BoardScopes.inForce(board, run)` reads the scope a
  run was polled under.
- **Rule set versions follow meaning.** A version is the hash of canonical content, so reformatting a file changes
  nothing and changing a weight registers a new version; results already computed keep naming the old one
  (ADR-0008 addendum).

## Running

The application imports its configuration and then, when asked, runs once and exits:

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments="--jobradar.scan.mode=run --spring.main.web-application-type=none"
```

`run` polls the boards the intents select, writes the report into `reports/` and marks it reviewed; `rebuild`
re-parses every recorded attempt from the archive, recomputes and writes a report without touching the network or
the reviewed mark, which is what calibrating a profile or a rule wants. `off`, the default, does neither.

| Setting | Default | What it bounds |
|---|---|---|
| `jobradar.scan.posting-pages-per-board` | 200 | posting pages one board may fetch in one run; the rest follow in later runs (ADR-0021 §4) |
| `jobradar.scan.gone-after-missing` | 3 | complete listings in a row without a posting before it is gone (ADR-0005) |
| `jobradar.scan.lock-at-most-for` | 3 hours | how long a run's lock outlives a process that died holding it |
| `jobradar.archive.keep-bodies-for` | 30 days | how long a body that is no longer the latest answer to its request is kept (ADR-0003) |
| `jobradar.report.dir` | `reports` | where reports are written; ignored by git, since they hold real data |

A board's scope that names countries also lets a sitemap board skip pages whose address names a place its earlier
pages showed to be elsewhere (ADR-0021 addendum of 2026-10-01): declare the countries a company's board is for.

