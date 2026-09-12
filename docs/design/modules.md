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
    ├── company/                 companies, boards, scope, file import
    ├── discovery/               careers URL → provider + slug, probe, proposal
    ├── adapter/                 one package per provider + generic schema.org / RSS readers
    ├── posting/                 identity, grouping, continuation links, content versions
    ├── presence/                observations, absence derivation, targeted URL checks
    ├── interpretation/          normalisation, skills, derived attributes, flags
    ├── scoring/                 profiles, terms, exclusions
    ├── market/                  slices, two metrics, period modes, comparison
    ├── search/                  index projection, watermark, rebuild
    ├── report/                  markdown export, delta sections
    ├── notify/                  queue, digest assembly, email and Telegram delivery
    ├── person/                  people, intents, subscriptions, channels, annotations
    ├── scan/                    run orchestration: the pipeline itself
    └── web/                     Thymeleaf and HTMX controllers
```

## Enforced rules

1. **`harvest` depends on no `radar` package.** The words vacancy, company and skill do not appear in
   it.
2. **Schema foreign keys point the same way as code dependencies:** `person` → `radar` → `harvest`,
   never back (see [data-model.md](data-model.md)).
3. **Provider names live only in `radar.adapter`.** Greenhouse, Lever, Ashby, Workable,
   SmartRecruiters, Recruitee, Teamtailor, Personio, Luxoft appear nowhere else.
4. **No HTTP client is created outside `harvest.fetch`.** This is what makes politeness, robots.txt
   and host limits impossible to bypass by accident, and what lets the whole domain be tested without
   a network (ADR-0012).
5. **`web` depends on the domain; nothing depends on `web`.** No cycles between `radar` packages.

## The pipeline, and who owns each step

| Step | Owner | Transaction |
|---|---|---|
| Select boards for this run by intent scope | `radar.scan` | — |
| Check robots, apply host delay and concurrency | `harvest.robots`, `harvest.hostlimit` | — |
| Fetch pages, conditional requests, retries | `harvest.fetch` | intake commit |
| Store snapshots, record the fetch outcome | `harvest.archive`, `harvest.run` | intake commit |
| Parse **from the archive** into postings | `radar.adapter` | interpretation commit |
| Identity, grouping, content versions | `radar.posting` | interpretation commit |
| Observations, presence projection, targeted checks | `radar.presence` | interpretation commit |
| Normalisation, skills, attributes, flags | `radar.interpretation` | interpretation commit |
| Scores and terms | `radar.scoring` | interpretation commit |
| Index what this run touched | `radar.search` | after the run closes |
| Delta, digest, queue rows | `radar.report`, `radar.notify` | after the run closes |

Two commits per source, and a run is not a transaction (ADR-0006). A failing source produces an
outcome, not an aborted run.

## What each context may assume

`harvest` may assume: it is given an address, a politeness policy and a run to attribute the attempt
to. It never decides whether a listing is complete, how many pages exist, or what a response means —
those are provider knowledge and belong to the adapter (ADR-0002).

`radar` may assume: any byte sequence it needs is already in the archive, and reaching the network is
someone else's job. This is what makes re-parsing after a broken adapter the normal path rather than a
special one.
