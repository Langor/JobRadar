# Data model

Derived from ADR-0001 … ADR-0024. Three schemas, and the separation between them is load-bearing.

| Schema | Owns | May reference |
|---|---|---|
| `harvest` | transport: sources, runs, fetch attempts, snapshots | nothing outside itself |
| `radar` | the market: companies, boards, postings, content, attributes, skills, scores | `harvest` |
| `person` | personal data: people, intents, subscriptions, channels, annotations, notifications | `radar`, `harvest` |

Foreign keys point in one direction only — `person` → `radar` → `harvest` — matching the code
dependency rules (ADR-0011). Erasing a person deletes their rows in `person` and nothing else
(ADR-0015); the market data and the archive are untouched.

## `harvest` — transport and archive

**`harvest.source`** — one pollable address with its politeness and health. No domain vocabulary.

| Column | Notes |
|---|---|
| `id`, `key` | `key` is the stable canonical identifier, e.g. `greenhouse:amdaris` |
| `host`, `base_url` | `host` is the unit of politeness and of failure (ADR-0013, ADR-0019): the lower-case host name, with the port only when the address names one |
| `politeness_delay_ms`, `max_concurrency` | per host, enforced by a keyed semaphore; a host shared by several sources gets the strictest of their policies, and a `Crawl-delay` in its robots.txt is a floor on the delay |
| `robots_state`, `robots_checked_at` | `allowed` / `blocked` / `unknown`: the latest verdict on the source's own requests. It does not change `state` |
| `state` | `candidate` / `active` / `disabled` / `blocked_by_robots` / `closed` (ADR-0014). Declared by a person through the configuration; the fetcher never moves it (ADR-0014 addendum) |
| `candidate_verdict` | why a candidate was not connected — the research log as data. A candidate must have one (`source_candidate_states_its_verdict`) |
| `origin` | `declared` by the configuration, or `followed`: registered on first use for the host of a page a copy's link led to, keyed `page:<host>` (ADR-0026, V11). A followed source's bodies live out the archive's window and no longer (ADR-0003 addendum of 2026-10-05) |
| `terms_of_use` | e.g. the mandatory followed backlink required by RemoteOK (ADR-0013) |
| `last_success_at`, `consecutive_failures` | health across runs, deliberately not in library memory (ADR-0019); moved one step per attempt by the adapter's verdict, so a parse error counts and a skipped attempt does not |

**`harvest.run`** — `id`, `trigger` (`schedule` / `manual`), `started_at`, `finished_at`, `status`
(`running` / `completed` / `completed_with_errors` / `failed` / `abandoned`), `correlation_id`.
Counters are **not** stored: they are derived from per-source rows (ADR-0006). The status a run is closed
with comes from its attempts: all successful (`ok_full`, `ok_partial`, `not_modified`) is `completed`, none
is `failed`, anything between is `completed_with_errors`; an attempt left without a verdict counts as
unsuccessful.

**`harvest.fetch_attempt`** — one attempt to read one source in one run. The transport opens it with its
first exchange and writes the error and duration columns; the adapter closes it with the outcome and
completeness (ADR-0002).

| Column | Notes |
|---|---|
| `run_id`, `source_id`, `url` | |
| `outcome` | `ok_full` / `ok_partial` / `not_modified` / `not_found` / `blocked_by_robots` / `transient_error` / `parse_error` / `skipped` (ADR-0005) |
| `completeness` | `complete` / `partial_structural` / `partial_truncated` — only `complete` is evidence of absence. A CHECK ties it to the outcome: `ok_full` is complete, `ok_partial` is partial, `not_modified` inherits either from its snapshot, every other outcome has none (invariant 3) |
| `http_status`, `error_kind`, `error_message`, `duration_ms` | the last failure of the attempt, if any, and the time its exchanges took. `error_kind` is an enum so metrics can count error types; `body_too_large` is a body over the configured cap |

**`harvest.fetch_page`** — `fetch_attempt_id`, `page_no`, `snapshot_id`, `url`, `method`,
`request_body`, `http_status`, `response_headers` (jsonb), `requested_at`, `received_at`. A paginated
board is several pages of one attempt; a 304 is a page row pointing at the **previous** snapshot
(ADR-0003). Method and request body are archived with the response, because a page queried by POST
cannot be replayed without the body that produced it (ADR-0022). Each hop of a redirect is a page of its
own, with its 3xx and no snapshot. Validators for the next conditional request are read from the
`response_headers` of the last successful page for the same request, so an attempt of many pages holds no
second copy of them.

**`harvest.snapshot`** — `id`, `body_sha256` (unique), `body`, `byte_size`, `content_type`,
`declared_charset`, `codec` (`identity` / `zstd`), `dictionary_id`, `pruned_at`, `created_at`.
Content-addressed, so an unchanged board costs a reference rather than another copy. Insertion is
insert-on-conflict-do-nothing followed by a re-read, never check-then-insert (ADR-0006). The body is
the one received after transport decompression (ADR-0003), stored compressed with zstd against a
dictionary of its host when that pays; `byte_size` and the hash are those of the body as received, and
the archive checks the hash on every read, since the database can check it only for a body stored as
it came. A body past the retention window and no longer the latest answer to its request is removed,
and `pruned_at` says when (ADR-0003 addendum of 2026-10-01). `content_type` and `declared_charset` are
those of the first response that carried it.

**`harvest.snapshot_dictionary`** — `id`, `host`, `media_type`, `body`, `created_at`: a body a host
served, kept whole as the dictionary its later bodies of the same media type are compressed against.
A host gets a new one when its template changes enough that a body no longer packs, at most once a
day.

**`harvest.robots_cache`** — `host`, `body`, `availability`, `fetched_at`, `expires_at`. `availability` is the
RFC 9309 state: `available` (read; its rules apply), `unavailable` (4xx; everything allowed) or
`unreachable` (5xx, 429 or no answer; everything disallowed). Only an available file keeps a body. An answer
is trusted for 24 hours; when its host stops answering, an expired answer keeps applying, a file or that there is none,
and is asked for again after an hour. `unreachable` is stored only for a host never heard from.

**`shedlock`** — the standard ShedLock table (ADR-0006).

## `radar` — the market

**`radar.rule_set_version`** — every versioned rule set in one table: `id`, `kind` (`dictionary` /
`normalisation` / `scoring_profile` / `market_gate` / `attribute_precedence`), `content_hash`,
`content` (jsonb — the full rule set, so history stays self-contained even if the file later changes
or is not committed), `registered_at`. Self-registering on startup (ADR-0008); `(kind, content_hash)`
is unique, so two intents with identical profiles share one version and therefore one set of scores.
The hash is of canonical JSON — keys sorted, absent fields left out — so reformatting a file registers
nothing new (ADR-0008 addendum); `content` stores that JSON.

Every reference to a rule set names the kind it expects: beside `profile_version_id` sits a stored
constant `profile_kind = 'scoring_profile'`, and the foreign key covers both columns against
`(id, kind)`. A plain key would accept a dictionary id where a profile id belongs, and comparability
(ADR-0008) rests on every result naming the right versions. Which references are mandatory:

| Reference | Required | Why |
|---|---|---|
| `skill_mention.dictionary_version_id`, `score.profile_version_id`, `score.dictionary_version_id`, `score.attributes_version_id` | yes | part of the result's key |
| `attribute.rules_version_id` (`attribute_precedence`) | yes | each version keeps its own effective value |
| `market_snapshot.gate_version_id`, `market_snapshot.dictionary_version_id` | yes | two slices compare only when both match |
| `person.intent.profile_version_id` | yes | an intent without a profile cannot be scored |
| `posting.normalisation_version_id` | together with `similarity_key` | the adapter inserts the posting; linking computes the key after the run |

A scoring profile is weights over skills, stored here rather than in `person`. It identifies nobody:
once erasure removes the intents that point at it, nothing links it to a person.

**`radar.company`** — `id`, `canonical_key` (unique, stable), `display_name`, `normalised_name`,
`country`, `careers_url`, `sector`, `informational_flags` (jsonb — e.g. bank screening, zero weight
per ADR-0010), `state` (`unresolved` / `active` / `board_closed`), `also_known_as` (text[]), `created_at`. Renaming is
a display change, never an identity change (ADR-0004). Imported idempotently by `canonical_key`; import never
deletes (ADR-0009). `normalised_name` is a fixed fold — no diacritics, lower case, whitespace collapsed — and nothing
compares by it; names are compared under the normalisation rules. `also_known_as` holds the names the employer goes by
on boards of many employers, as written there; linking compares them, and the display name, folded and without legal
forms, and the import refuses a name two companies would go by (ADR-0004 addendum of 2026-10-05). `state` follows the
file: a company whose careers page is gone is `board_closed`, one with an active board is `active`.

**`radar.board`** — the domain view of a source: `id`, `company_id` (absent for a board of many
employers, whose employer is an attribute of each vacancy — ADR-0024), `harvest_source_id` (unique),
`extraction_kind` (`ats_feed` / `schema_org` / `rss` / `embedded_json` / `css` / `sitemap` —
ADR-0021), `provider`, `slug`, `declares_complete`, `discovery_state` (`auto_confirmed` / `proposal` /
`confirmed` / `rejected`), `discovery_evidence` (jsonb: which URL matched, what the probe answered).
An `ats_feed` board names its provider and slug; a board discovery accepted or proposed keeps its
evidence (invariant 13). The provider is unconstrained text, because a board of a known kind is added
as data alone (ADR-0014, tier 1); whether the design can read it is the adapters' answer. Kind, provider
and slug are a board's identity, and a board does not move between companies (ADR-0014 addendum).
`declares_complete` is what the kind of listing allows, lowered where the file says so (ADR-0013
addendum). `excluded_paths` (V13, `text[]`, empty by default) holds the path prefixes under which a
sitemap's addresses are not posting pages, as the owner declared them; only a sitemap may have any
(`board_excludes_paths_of_a_sitemap_only`), and they can only exclude (invariant 5, ADR-0021 addendum of
2026-10-13).

**`radar.board_scope`** — what a board claims to cover, as a history (ADR-0014 addendum): `id`,
`board_id`, `effective_after_run_id` (the row applies to runs after this one; null: from the beginning;
unique with `board_id`), `countries`, `work_arrangements`, `role_families`, `languages` (arrays),
`declared_at`. The current scope is the row with the latest run; the scope in force for run N is the row
with the greatest run below N. A change made before any run has read the latest row corrects it in place
(ADR-0014 addendum of 2026-09-30). A null restriction covers everything on its axis; an empty one is refused, since
it would read as covering nothing. Scope decides which intents poll a board **and** whether its absence
counts at all.

**`radar.posting`** — identity (ADR-0004): `id`, `board_id`, `external_id`, unique together.

| Column | Notes |
|---|---|
| `vacancy_group_id` | grouping, never destructive merging. Never null: the group is created with the posting, so no posting is missing from the index for want of one; linking moves it to its linked postings' group |
| `similarity_key`, `normalisation_version_id` | not identity: `company:<canonical key>\|<title>`, or `name:<employer>\|<title>` for an employer no company goes by, each normalised. Written by linking after every run and rebuild under the rules in force; null together where the posting names no employer or its title is nothing but noise |
| `first_observed_run_id` | "new" is derived from this, never stored as a state (ADR-0005) |
| `presence_state`, `missing_streak`, `last_confirmed_at`, `gone_at` | cached projection, recomputable. `presence_state` is `active` / `gone`, and `gone_at` is set exactly when it is `gone`. "Missing" is `missing_streak > 0`; staleness and "not confirmed for N days" are computed at read time (ADR-0005 rules 4 and 7). The streak is not tied to the state: the threshold lives in configuration, and a targeted check can end a posting at any streak |
| `index_lastmod` | the `lastmod` a sitemap-indexed source reported; gates whether the posting page is fetched at all (ADR-0021) |
| `stated_identifier` | the identifier the posting's own page states for it, such as a requisition number (V11). Kept with the posting, never in a content version, so its arrival changes nothing a posting says; linking matches it (ADR-0004 addendum of 2026-10-05) |

**`radar.vacancy_group`** — `id`, `created_at`. The vacancy as the reader thinks of it: the postings joined by links,
a projection recomputed by every linking, each set keeping the group its earliest posting had; a group left with no
posting is removed. A group never holds two postings of one board, but for a posting and the one of its board it
continues, while one of them is away. Its presented form leads with the employer's own
posting, else the best described, and takes from the others what that one leaves unknown, but never a level, a stack or
a language (ADR-0004 addendum of 2026-10-05).

**`radar.posting_link`** — `from_posting_id`, `to_posting_id`, `kind` (`continuation` /
`cross_source`), `evidence`, `created_at`. A recorded fact rather than a consequence of current rules,
so changing normalisation does not dissolve it (ADR-0008). `from` is the copy, `to` the posting it copies — the
employer's own where one of the two is. Evidence is `{"by": "address", "url", "external_id"}`, the copy's link holding
the other posting's identifier; `{"by": "identifier", "identifier"}`, an identifier one posting's page states held whole
by a posting of the same employer on another board; or `{"by": "similarity", "key", "normalisation_version"}`, one
posting with the key on each of two boards. A `continuation` goes from a posting a board published again to the one it
replaced, `{"by": "continuation", "key", "normalisation_version"}` (ADR-0004 addendum of 2026-10-05, package 8).

**`radar.posting_content`** — one version per real change: `id`, `posting_id`, `fingerprint` (unique
with `posting_id`), `snapshot_id`, `observed_at` (the snapshot's time, not processing time —
ADR-0003), `title`, `title_normalised`, `city_raw`, `city_normalised`, `country`, `url`,
`published_at`, `published_at_provenance` (`provider_field` / `markup` / `estimated`), `description`,
`language`, `employer_name` (the employer the posting names, as it names it — ADR-0024), `parsed_item`
(jsonb — what the adapter extracted, for debugging a schema change, and the provider's structured
fields interpretation reads). A publication date later than the moment the posting was read is not
stored (ADR-0016 addendum of 2026-10-01). A read that says what the latest version says, with a later date or none, or
its places in another order, adds no version; a posting is dated by the earliest date any of its versions states
(ADR-0016 addendum of 2026-10-05). `city_normalised` is not used: the city is an attribute.

**`radar.observation`** — `posting_id`, `fetch_attempt_id` (unique together), `observed_at`. **Only
presence is recorded.** Absence is derived: a posting with no observation for a `complete` attempt of
its board was absent then. That keeps the largest table as small as possible while staying fully
recomputable from the archive (ADR-0005).

**`radar.presence_event`** — `posting_id`, `fetch_attempt_id`, `kind` (`appeared` / `reappeared` / `changed` /
`disappeared`), `content_id`, `occurred_at` (the snapshot's time), unique by posting, attempt and kind. The four kinds of
change of ADR-0016 point 3, each an event of the attempt that showed it and so of that attempt's run, which is how the
delta asks "what happened after run N". What appeared or changed names the content version, which must be the
posting's own (`presence_event_content_is_its_postings`, over a `(id, posting_id)` key of `posting_content`); a return
or a disappearance names none (`presence_event_content_fits_its_kind`). Derivable from the journal and the content
versions, it starts with the first run after V8 and only live attempts write it: a re-parse after an adapter changed
adds versions that are not changes on the market (ADR-0005 addendum of 2026-10-02).

**`radar.posting_check`** — every targeted check of a posting's own page (ADR-0005 rule 3, ADR-0026; V11): `id`,
`posting_id`, `fetch_attempt_id` (unique together; the attempt of the followed host's source), `url`, `checked_at` (the
answer's time), `verdict` (`described` / `present` / `absent` / `expired` / `moved_away` / `closed_text` / `refused`,
mirrored by `radar.presence.PageVerdict`). `absent` and `expired` end a posting at once; `moved_away` and `closed_text`
when the check before found a sign too; `refused` proves nothing. Read for the interval between checks and for the
report's coverage of followed hosts. Written by `radar.presence`.

**`radar.attribute`** — ADR-0018. Several rows per attribute are allowed, so conflicts stay visible:
`posting_content_id`, `attribute` (`role_family` / `role_stack` / `seniority` / `work_arrangement` /
`remote_scope` / `employment_type` / `language_requirement` / `city` / `country`), `value`, `provenance`
(`provider_field` / `markup` / `text_inference`), `confidence` (`high` / `low`), `evidence`,
`rules_version_id`, `is_effective`. The effective value is resolved by the per-attribute precedence rule
set; `is_effective` caches that resolution for queries, at most one per content, attribute and rules
version for a single-valued attribute, since results of earlier versions are kept (ADR-0008). City,
country, remote scope and language requirement are multi-valued: every value of a posting in three cities
is effective at once. A city is a key of the places in the attribute rules, a country an ISO code, and a
remote scope a region key or the country codes it opens the posting to. A language requirement is read from a phrase
that asks for the language, and from the language the description is written in (ADR-0018 addendum of 2026-10-02). Seniority, employment type, work
arrangement, role family and role stack have closed vocabularies, each with `unknown` (ADR-0018 and its
addenda; `lead` covers staff, `principal` covers architect, `jvm` means Java and Kotlin). Manual overrides are not here: they are authored, so they live in
`person.annotation` (ADR-0018 addendum).

**`radar.skill_mention`** — `posting_content_id`, `dictionary_version_id`, `skill_key` (the key),
`matched_alias` (the evidence), `in_title`. One row per skill per content version however many times
it occurs, and parents are materialised too, so OpenShift yields both OpenShift and Kubernetes
(ADR-0013, ADR-0017).

**`radar.score`** — `posting_content_id`, `profile_version_id`, `dictionary_version_id`,
`attributes_version_id` (unique together), `outcome` (`scored` / `excluded`), `exclusion_reason`,
`total`, `computed_at`. Note what is absent: no person, no presence. A score is a function of content
and of the profile, dictionary and attribute rule versions (ADR-0010 and its addendum, invariant 6),
so two intents on the same profile version share it and nothing personal leaks into `radar`. An excluded score has a reason and no total; a scored one has a total and no reason.

**`radar.score_term`** — `score_id`, `kind` (`core` / `adjacent` / `cap` / `bonus` / `penalty`),
`rule_key`, `label`, `points`, `evidence`. The cap is a visible term: "nine adjacent found, six
counted". Caps and penalties take points away, the other kinds add them.

**`radar.posting_flag`** — `posting_id`, `flag` (`evergreen` / `incomplete_source` / `date_unknown` /
`needs_review`), the two together the key, `reasons` (jsonb), `computed_at`. A current projection like
presence, recomputed wholesale; no rules version, because none of the five rule sets produces it, and
its versioned inputs — attributes — carry their own.

**`radar.market_snapshot`** — a saved slice, for reproducible comparison: `id`, `filters` (jsonb),
`mode` (`flow` / `stock`), `period_from`, `period_to`, `gate_version_id`, `dictionary_version_id`,
`result` (jsonb), `computed_at`. Two snapshots are comparable only when both version ids match
(ADR-0017). Stock is taken at one date, stored as `period_from = period_to`. As built (addendum of 2026-11-11):
each run's flow is saved with `filters` `{"gate": "certain"}` and a `result` of `vacancies`, `employers`,
`on_trust`, `undated`, `vacancies_before` and `skills`, a row per skill with its counts, shares and change.
A slice whose period before starts earlier than collection did carries `collected_from`, the day collection
began, and no change in any row (addendum of 2026-11-16): such a slice is compared with nothing.

**`radar.projection_state`** — `name` (`search_index`), `last_indexed_run_id`, `updated_at`. The
watermark is counted in runs, never in timestamps, because concurrent per-source commits make a
timestamp watermark silently lose rows (ADR-0007).

## `person` — personal data

Erasure is one `DELETE` of a `person.person` row. Every cascade stays inside this schema: person →
intent, delivery channel, annotation; intent → intent board, subscription; subscription →
notification, whose payload is personal too. References into `radar` and `harvest` never cascade.

**`person.person`** — `id`, `key` (unique, lower kebab case, chosen by the owner and never changed),
`display_name`, `created_at`. One row in v1. An email address is not an identity: it is a delivery
channel, and sign-in methods get their own table with authentication (ADR-0015 addendum).

**`person.intent`** — `id`, `person_id`, `name`, `criteria` (jsonb, canonical: countries, cities,
work arrangements, countries a remote vacancy must be open to, employment types, role families,
languages), `profile_version_id`, `freshness_days`,
`source_selection` (`by_scope` / `explicit`), `last_reviewed_run_id`, `yields_to_intent_id`, `created_at`. Two rows
from day one: Bucharest onsite or hybrid, and remote from Romania (ADR-0015). `yields_to_intent_id` names another intent
of the same person — the reference is over `(id, person_id)` — that has priority in its cities: a vacancy there that is
not stated remote is that intent's alone. It never names the intent itself, and removing the intent it names sets it
null (ADR-0015 addendum of 2026-10-05). `unknown_matches_from` (V12, nullable) is the score from which a vacancy whose
role or stack is unknown is shown among the intent's matches rather than asking for a look; null sends every such
vacancy to a look (ADR-0016 addendum of 2026-10-08).

**`person.intent_board`** — `intent_id`, `board_id`, `mode` (`included` / `excluded`): explicit
overrides on top of scope matching.

**`person.delivery_channel`** — `id`, `person_id`, `kind` (`email` / `telegram`), `address`,
`verified_at`. Imported from the private intents file, one of each kind per person; a Telegram address is a chat id.
`verified_at` is set by the first successful delivery. A changed address is a new row, and the old one goes when no
subscription names it (ADR-0015 addendum of 2026-10-02).

**`person.subscription`** — `id`, `person_id`, `intent_id`, `channel_id`, `min_score`,
`max_age_days`, `mode` (`digest` / `immediate`), `schedule` (exactly when a digest),
`last_delivered_run_id`, `active`. Two thresholds, not one (ADR-0016). The intent and the channel are
referenced together with `person_id`, so one person's intent can never be delivered to another
person's channel. Removing a channel that subscriptions still use fails instead of dropping them. One subscription per
intent and channel (`subscription_is_one_per_intent_and_channel`, V9). Imported with the intents; a digest's schedule is
`after_run` while runs are started by hand.

**`person.notification`** — the queue for non-derivable side effects (ADR-0007): `id`,
`subscription_id`, `dedup_key` (unique per subscription, so one event reaches every channel of an
intent once), `payload` (jsonb), `state` (`pending` / `sent` / `failed`), `attempts`, `last_error`,
`created_at`, `not_before`, `sent_at`. Claimed with `FOR UPDATE SKIP LOCKED` through a partial index
on `not_before` over pending rows. `not_before` starts at `created_at` and moves forward after a failed
attempt, so a failing message waits instead of being retried in a tight loop. As built (ADR-0016 addendum of
2026-10-02): a key `posting:<id>` per vacancy, so a vacancy reaches a subscription once, and `run:<id>` per run, the line
a digest opens with; the payload is a copy of what the message says, with `kind` `vacancy` or `run` and the event
(`appeared` / `crossed`). Five failed attempts make a notification `failed`.

**`person.annotation`** — `id`, `person_id`, `posting_id`, `kind` (`score_term` /
`attribute_override` / `note`), `attribute`, `value`, `points`, `reason`, `created_at`. Human judgement
that recomputation must never overwrite (ADR-0010, ADR-0018), and the concrete reason the
personal/market split pays off: erasure removes these and leaves the market intact. An override names
its attribute and a value from the same vocabulary `radar.attribute` accepts; a manual score term has
points and a reason and is added beside the computed score, never into it; a note has text in `value`.
Recomputation writes only to `radar`, so it cannot reach these (invariant 7).

## Elasticsearch document

One document per **vacancy group**, not per posting, so market metrics are not inflated by duplicates.
Rebuilt from Postgres at any time (ADR-0007). As built (ADR-0007 addendum of 2026-11-11): the fields are those of
`src/main/resources/search/vacancies-index.json`, whose mapping is strict, and the document is the vacancy
`radar.report.Catalogue` assembles, the same one a report shows.

```
{
  "vacancy_id":          4711,                      // the vacancy group
  "title":               "Senior Java Developer (Java 21, GCP)",
  "employer":            "Example Bank",            // employer.key: the same, folded, for counting employers
  "company_id":          12,                        // when the leading posting's board is an employer's own
  "board":               "sitemap:careers.example.com",
  "also_on":             [ "hipo.ro" ],
  "url":                 "https://...",
  "locations":           [ "Bucharest, Romania" ],  // as the posting wrote them
  "city":                [ "bucharest" ],
  "country":             [ "RO" ],
  "work_arrangement":    "hybrid",
  "remote_scope":        [],
  "employment_type":     "permanent",
  "seniority":           "senior",
  "role_family":         "backend",
  "role_stack":          "jvm",
  "languages":           [ "en" ],                  // written in, or asked for

  "published_at":        "2026-09-01T00:00:00Z",
  "published_estimated": false,                     // true: no date stated, placed by first_seen_at
  "first_seen_at":       "2026-09-02T08:00:00Z",
  "last_confirmed_at":   "2026-11-11T11:24:00Z",
  "gone_at":             null,
  "active":              true,

  "skills":              [ "java", "spring-boot", "kubernetes", "kafka" ],
  "skills_in_title":     [ "java" ],
  "dictionary_version":  87,
  "gate":                { "version": 210, "passes": true, "certain": true, "unknown": [] },

  "scores":              [ { "profile_version": 211, "excluded": false, "total": 36 } ],   // nested
  "flags":               [ "incomplete_source" ],
  "description":         "full text; .english and .russian are stemmed",
  "generation":          "the pass that wrote it"
}
```

Why these fields and not others:

- `published_at`, `first_observed_at` and `gone_at` make both analytics modes pure aggregations:
  **flow** filters on `published_at`, **stock at a date** filters the life interval (ADR-0017).
- `skills` is a flat keyword array, so the vacancy metric is a `terms` aggregation and the company
  metric is the same aggregation with a `cardinality` sub-aggregation on `employer.key` — the two
  metrics the analytics feature exists for. The employer's name counts, not `company_id`: a board of
  many employers has no company.
- `gate.certain` is what a slice filters on: passes with nothing taken on trust (ADR-0017 addendum of
  2026-11-11). `gate.passes` with `gate.unknown` says how many more passed on an unknown.
- `generation` names the indexing pass; a pass removes the documents it did not write, which is how a
  vacancy whose group is no more leaves the index.
- `scores` is a list keyed by profile version, so a profile change does not alter the document shape;
  re-indexing after a recompute takes seconds (ADR-0008).
- `description` is analysed with the analyser chosen by `language`, and it is the only field that
  needs highlighting.
- Comparing two slices uses `significant_terms` with one slice as background — the one capability
  here that Postgres does not offer out of the box, and therefore the honest justification for
  running a search engine at this volume (ADR-0017).
