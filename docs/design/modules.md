# Module structure and dependency rules

One Maven module, one deployable, two bounded contexts as packages, five rules enforced by an
architecture test (ADR-0001, ADR-0011).

```
dev.jobradar
├── harvest/                     ← domain-agnostic context
│   ├── source/                  registry rows, politeness policy, health
│   ├── robots/                  robots.txt fetch, cache, evaluation
│   ├── fetch/                   HTTP client, three timeouts, retries, conditional requests
│   ├── hostlimit/               keyed semaphore and per-host failure guard
│   ├── archive/                 content-addressed snapshot store
│   └── run/                     run lifecycle, fetch attempts, outcomes
│
└── radar/                       ← core domain
    ├── company/                 companies, boards, scope, file import; declares Providers
    ├── discovery/               careers URL → provider + slug, probe, proposal
    ├── adapter/                 one package per provider + generic readers; implements Providers
    ├── posting/                 identity, grouping, continuation links, content versions
    ├── presence/                observations, absence derivation, targeted URL checks
    ├── interpretation/          normalisation, skills, derived attributes, flags
    ├── scoring/                 profiles, terms, exclusions
    ├── market/                  slices, two metrics, period modes, comparison
    ├── search/                  index projection, watermark, rebuild
    ├── report/                  markdown export, delta sections, the findings a digest shares with the report
    ├── notify/                  queue, digest assembly, Telegram delivery (ADR-0025)
    ├── person/                  people, intents, subscriptions, channels, annotations
    ├── scan/                    run orchestration: the pipeline itself, and the configuration import
    └── web/                     Thymeleaf and HTMX controllers
```

## Enforced rules

1. **`harvest` depends on no `radar` package.** The words vacancy, company and skill do not appear in
   it.
2. **Schema foreign keys point the same way as code dependencies:** `person` → `radar` → `harvest`,
   never back (see [data-model.md](data-model.md)).
3. **Provider names live only in `radar.adapter`.** Greenhouse, Lever, Ashby, Workable,
   SmartRecruiters, Recruitee, Teamtailor, Personio, Luxoft, Workday, Taleo and the providers the source
   research settled appear nowhere else. The company import treats a provider as an opaque word and asks
   `Providers` — an interface `radar.company` declares and `radar.adapter` implements — whether the design
   can read it, so the adapters may depend on boards and the import never on them.
4. **No HTTP client is created outside `harvest.fetch`**, except the one class that delivers a digest,
   `radar.notify.TelegramBotApi` (ADR-0025). This is what makes politeness, robots.txt and host limits impossible to
   bypass by accident, and what lets the whole domain be tested without a network (ADR-0012).
5. **`web` depends on the domain; nothing depends on `web`.** No cycles between `radar` packages.

## The pipeline, and who owns each step

| Step | Owner | Transaction |
|---|---|---|
| Select boards for this run by intent scope | `radar.scan` | — |
| Check robots, apply host delay and concurrency | `harvest.robots`, `harvest.hostlimit` | — |
| Fetch pages, conditional requests, retries | `harvest.fetch` | intake commit |
| Store snapshots, record the fetch outcome | `harvest.archive`, `harvest.run` | intake commit |
| Parse **from the archive** into postings | `radar.adapter` | interpretation commit |
| Identity, content versions | `radar.posting` | interpretation commit |
| Observations, presence projection, targeted checks | `radar.presence` | interpretation commit |
| Normalisation, skills, attributes, flags | `radar.interpretation` | interpretation commit |
| Scores and terms | `radar.scoring` | interpretation commit |
| Similarity keys, cross-source links, vacancy groups | `radar.posting` | linking commit, once every board is read |
| Remove the layers older than the one before those in force | `radar.interpretation`, `radar.scoring`, called by `radar.scan.RetiredLayers` | two commits, after linking |
| Write the search index whole from `radar.report.Catalogue` | `radar.search`, called by `radar.scan.Indexing` | after the run closes; the watermark in its own commit |
| The flow slice of thirty days, saved, and each profile against it | `radar.market`, counted by `radar.search.IndexCounts`, assembled by `radar.scan.MarketSection` | after the index is written; the snapshot in its own commit |
| Delta, digest, queue rows | `radar.report`, `radar.notify` | after the run closes |

Two commits per source, and a run is not a transaction (ADR-0006). A failing source produces an
outcome, not an aborted run.

As built (ADR-0006 addendum of 2026-10-01): `radar.scan.Scan` takes the run's lock and polls the
selected boards side by side, one virtual thread each; `SourceScan` collects through the board's
adapter outside any transaction and parses the archived attempt; `SourceInterpretation.apply` is the
interpretation commit, calling `Postings`, `Presence`, `Understanding` (interpretation and scores) and
the attempt's verdict; `RunReport` writes the report through `radar.report`. After the run closes,
`harvest.archive.ArchiveRetention` prunes bodies past the window.

As built in package 10: `radar.adapter.AttemptArchive` turns an attempt's recorded pages into requests by
`harvest.fetch.RecordedPage.leadsTo`, the fetcher's own rule for where a redirect leads, so a redirect that was not
followed ends its request (ADR-0022 addendum of 2026-10-13). A listing may name postings it withholds
(`radar.adapter.Withheld`); `SourceInterpretation` tells each by the one posting of the board it fits and hands them to
`Presence`, which leaves them as they were, or closes the attempt as partial when one cannot be told. `SourceScan` names
a board's unread pages in its outcome and asks the archive, through `AttemptArchive`, in how many of the board's latest
attempts in a row each was asked for.

As built in package 7: once every board of a run or a rebuild is applied, `Scan` has `radar.posting.Linking` compute the
similarity keys under the normalisation rules, record the cross-source links and regroup, as one transaction; the
normalisation is interpretation's (`Normaliser`), the names companies go by `radar.company.Employers`. The report reads
vacancy groups and assembles each from its postings (`radar.report.VacancyGroups`).

As built in package 6: at most four interpretation commits run at once, the rest waiting in `SourceScan`; `Presence`
writes the presence events in the same commit. After the report, `RunDigest` has `radar.notify.Digests` queue each
subscription's digest — placed by `radar.report.Findings`, the report's own rules — and `Deliveries` sends each
channel what is due, one transaction per channel in `ChannelDelivery`, through `TelegramBotApi`.

As built in package 8: after the boards, and after the run's status is settled, `radar.scan.Following` follows the links
of copies to their own pages (ADR-0026): it asks `radar.report.Findings` which copies a report would show with no twin,
`radar.posting.Postings` which of them are on listings that are never evidence, and `radar.presence.Presence` when each
was last checked; registers each host as a source of its own through `harvest.source.SourceRegistry`; reads the pages
through `radar.adapter.PostingPages`, hosts side by side; and applies each host in its own commit, `FollowedHost`:
what a page described goes into its copy through `Postings` and `Understanding`, and every read is a check `Presence`
records. A rebuild has `Following.replay` read the followed attempts again from the archive. Linking then matches the
identifiers pages state and records continuations, and the report's coverage names the followed hosts and the boards
copies point to, which `radar.adapter` recognises from their addresses through `Providers.boardAt`.

The search index (ADR-0007 addendum of 2026-11-11) is written by `radar.search.SearchIndex` from the vacancies
`radar.report.Catalogue` assembles, each with the verdict of `radar.market.MarketGate`; so `radar.search` depends on
`radar.report` and `radar.market`, and neither depends on it. `radar.scan.Indexing` calls it after a run or a rebuild
and for `--jobradar.scan.mode=reindex`, and moves the watermark through `ProjectionState`. `radar.web.SearchController`
serves `VacancySearch` as JSON and as one page; it reads the intents only to name the profile whose score is shown.

A market slice (ADR-0017 addendum of 2026-11-11) is `radar.market.MarketSlices` asking `MarketIndex`, an interface
of `radar.market` that `radar.search.IndexCounts` implements: the engine's package depends on the market for the
gate, so the market reaches the index through its own interface and not through that package. The report's types
for the section are `radar.report`'s own; `radar.scan.MarketSection` fills them, so the report depends on neither.
Where collection began is asked through the same interface (`MarketIndex.collectedSince`, the day the earliest
vacancy of the index was first seen), and the section gives it to the slice as a day of its own time zone.

## Who writes each table

Each table has one writing package; others ask it (ADR-0023). Where a package computes a projection
cached in another package's table, it writes those columns only, and they are listed here.

| Table | Written by | Columns written by another package |
|---|---|---|
| `harvest.source` | `harvest.source` | — |
| `harvest.robots_cache` | `harvest.robots` | — |
| `harvest.run` | `harvest.run` | — |
| `harvest.fetch_attempt` | `harvest.run`, which opens it and records the adapter's verdict | `error_kind`, `http_status`, `error_message`, `duration_ms`: `harvest.fetch` |
| `harvest.fetch_page` | `harvest.fetch`, one row per exchange | — |
| `harvest.snapshot`, `harvest.snapshot_dictionary` | `harvest.archive`, which also compresses and prunes bodies | — |
| `harvest.shedlock` | the ShedLock library | — |
| `radar.rule_set_version` | `radar.interpretation` — one registration mechanism for every kind (ADR-0008); scoring and market already depend on interpretation | — |
| `radar.company`, `radar.board`, `radar.board_scope` | `radar.company`; discovery records its proposals through it | — |
| `radar.vacancy_group`, `radar.posting`, `radar.posting_link`, `radar.posting_content` | `radar.posting` | `posting.presence_state`, `missing_streak`, `last_confirmed_at`, `gone_at`: `radar.presence` |
| `radar.observation`, `radar.presence_event`, `radar.posting_check` | `radar.presence` | — |
| `radar.attribute`, `radar.skill_mention`, `radar.posting_flag` | `radar.interpretation` | — |
| `radar.score`, `radar.score_term` | `radar.scoring` | — |
| `radar.market_snapshot` | `radar.market` | — |
| `radar.projection_state` | `radar.search` | — |
| `person.person`, `person.intent`, `person.intent_board`, `person.delivery_channel`, `person.subscription`, `person.annotation` | `radar.person`; a report advances `intent.last_reviewed_run_id` through it, delivery `delivery_channel.verified_at` | `subscription.last_delivered_run_id`: `radar.notify` |
| `person.notification` | `radar.notify` | — |

The table is checked by `TableWritersTest`, which reads the SQL in `src/main/java`; it does not tell columns
apart, so the column exceptions above are held by review.

Reads may join across the tables of the reader's own context and of the contexts it depends on.
`harvest` reads nothing in `radar` or `person`; `radar.search` and `radar.market` read nothing in
`person`, because the index and the slices are what the public instance exposes (ADR-0015).

## What each context may assume

`harvest` may assume: it is given an address, a politeness policy and a run to attribute the attempt
to. It never decides whether a listing is complete, how many pages exist, or what a response means —
those are provider knowledge and belong to the adapter (ADR-0002).

`radar` may assume: any byte sequence it needs is already in the archive, and reaching the network is
someone else's job. This is what makes re-parsing after a broken adapter the normal path rather than a
special one.
