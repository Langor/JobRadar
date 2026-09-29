# Data model

Derived from ADR-0001 … ADR-0020. Three schemas, and the separation between them is load-bearing.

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
| `host`, `base_url` | `host` is the unit of politeness and of failure (ADR-0013, ADR-0019) |
| `politeness_delay_ms`, `max_concurrency` | per host, enforced by a keyed semaphore |
| `robots_state`, `robots_checked_at` | `allowed` / `blocked` / `unknown` |
| `state` | `candidate` / `active` / `disabled` / `blocked_by_robots` / `closed` (ADR-0014) |
| `candidate_verdict` | why a candidate was not connected — the research log as data |
| `terms_of_use` | e.g. the mandatory followed backlink required by RemoteOK (ADR-0013) |
| `last_success_at`, `consecutive_failures` | health across runs, deliberately not in library memory (ADR-0019) |

**`harvest.run`** — `id`, `trigger` (`schedule` / `manual`), `started_at`, `finished_at`, `status`
(`running` / `completed` / `completed_with_errors` / `failed` / `abandoned`), `correlation_id`.
Counters are **not** stored: they are derived from per-source rows (ADR-0006).

**`harvest.fetch_attempt`** — one attempt to read one source in one run.

| Column | Notes |
|---|---|
| `run_id`, `source_id`, `url` | |
| `outcome` | `ok_full` / `ok_partial` / `not_modified` / `not_found` / `blocked_by_robots` / `transient_error` / `parse_error` / `skipped` (ADR-0005) |
| `completeness` | `complete` / `partial_structural` / `partial_truncated` — only `complete` is evidence of absence |
| `http_status`, `error_kind`, `error_message`, `duration_ms` | `error_kind` is an enum so metrics can count error types |
| `etag`, `last_modified` | validators for the next conditional request |

**`harvest.fetch_page`** — `fetch_attempt_id`, `page_no`, `snapshot_id`, `url`, `method`,
`request_body`, `http_status`, `response_headers` (jsonb), `requested_at`, `received_at`. A paginated
board is several pages of one attempt; a 304 is a page row pointing at the **previous** snapshot
(ADR-0003). Method and request body are archived with the response, because a page queried by POST
cannot be replayed without the body that produced it (ADR-0022).

**`harvest.snapshot`** — `id`, `body_sha256` (unique), `body` (bytea, exactly as received),
`byte_size`, `content_type`, `declared_charset`, `created_at`. Content-addressed, so an unchanged
board costs a reference rather than another copy. Insertion is insert-on-conflict-do-nothing followed
by a re-read, never check-then-insert (ADR-0006).

**`harvest.robots_cache`** — `host`, `body`, `fetched_at`, `expires_at`.

**`shedlock`** — the standard ShedLock table (ADR-0006).

## `radar` — the market

**`radar.rule_set_version`** — every versioned rule set in one table: `id`, `kind` (`dictionary` /
`normalisation` / `scoring_profile` / `market_gate` / `attribute_precedence`), `content_hash`,
`content` (jsonb — the full rule set, so history stays self-contained even if the file later changes
or is not committed), `registered_at`. Self-registering on startup (ADR-0008).

**`radar.company`** — `id`, `canonical_key` (unique, stable), `display_name`, `normalised_name`,
`country`, `careers_url`, `sector`, `informational_flags` (jsonb — e.g. bank screening, zero weight
per ADR-0010), `state` (`unresolved` / `active` / `board_closed`), `created_at`. Renaming is a display
change, never an identity change (ADR-0004). Imported idempotently by `canonical_key`; import never
deletes (ADR-0009).

**`radar.board`** — the domain view of a source: `id`, `company_id`, `harvest_source_id` (unique),
`extraction_kind` (`ats_feed` / `schema_org` / `rss` / `embedded_json` / `css`), `provider`, `slug`,
`declares_complete`, `scope_country`, `scope_work_arrangement`, `scope_role_families` (array),
`scope_rules_version_id`, `discovery_state` (`auto_confirmed` / `proposal` / `confirmed` /
`rejected`), `discovery_evidence` (jsonb: which URL matched, what the probe answered). Scope decides
which intents poll it **and** whether its absence counts at all (ADR-0014).

**`radar.posting`** — identity (ADR-0004): `id`, `board_id`, `external_id`, unique together.

| Column | Notes |
|---|---|
| `vacancy_group_id` | grouping, never destructive merging |
| `similarity_key`, `normalisation_version_id` | recomputed when rules change; not identity |
| `first_observed_run_id` | "new" is derived from this, never stored as a state (ADR-0005) |
| `presence_state`, `missing_streak`, `last_confirmed_at`, `gone_at` | cached projection, recomputable |
| `index_lastmod` | the `lastmod` a sitemap-indexed source reported; gates whether the posting page is fetched at all (ADR-0021) |

**`radar.vacancy_group`** — `id`, `created_at`. The vacancy as the reader thinks of it; its presented
form is assembled from member postings by field preference — freshest non-empty value, longest
description (ADR-0004).

**`radar.posting_link`** — `from_posting_id`, `to_posting_id`, `kind` (`continuation` /
`cross_source`), `evidence`, `created_at`. A recorded fact rather than a consequence of current rules,
so changing normalisation does not dissolve it (ADR-0008).

**`radar.posting_content`** — one version per real change: `id`, `posting_id`, `fingerprint` (unique
with `posting_id`), `snapshot_id`, `observed_at` (the snapshot's time, not processing time —
ADR-0003), `title`, `title_normalised`, `city_raw`, `city_normalised`, `country`, `url`,
`published_at`, `published_at_provenance` (`provider_field` / `markup` / `estimated`), `description`,
`language`, `parsed_item` (jsonb — what the adapter extracted, for debugging a schema change).

**`radar.observation`** — `posting_id`, `fetch_attempt_id` (unique together), `observed_at`. **Only
presence is recorded.** Absence is derived: a posting with no observation for a `complete` attempt of
its board was absent then. That keeps the largest table as small as possible while staying fully
recomputable from the archive (ADR-0005).

**`radar.attribute`** — ADR-0018. Several rows per attribute are allowed, so conflicts stay visible:
`posting_content_id`, `attribute` (`role_family` / `role_stack` / `seniority` / `work_arrangement` /
`remote_scope` / `employment_type` / `language_requirement`), `value`, `provenance` (`provider_field`
/ `markup` / `text_inference` / `manual`), `confidence`, `evidence`, `rules_version_id`,
`is_effective`. The effective value is resolved by the per-attribute precedence rule set;
`is_effective` caches that resolution for queries.

**`radar.skill_mention`** — `posting_content_id`, `skill_key`, `matched_alias`, `in_title`,
`dictionary_version_id`, unique together. One row per skill per content version however many times it
occurs, and parents are materialised too, so OpenShift yields both OpenShift and Kubernetes
(ADR-0013, ADR-0017).

**`radar.score`** — `posting_content_id`, `profile_version_id`, `dictionary_version_id` (unique
together), `outcome` (`scored` / `excluded`), `exclusion_reason`, `total`, `computed_at`. Note what is
absent: no person. A score is a function of content and rule versions (ADR-0010), so two intents on
the same profile version share it and nothing personal leaks into `radar`.

**`radar.score_term`** — `score_id`, `kind` (`core` / `adjacent` / `cap` / `bonus` / `penalty`),
`rule_key`, `label`, `points`, `evidence`. The cap is a visible term: "nine adjacent found, six
counted".

**`radar.posting_flag`** — `posting_id`, `flag` (`evergreen` / `incomplete_source` / `date_unknown` /
`needs_review`), `reasons` (jsonb), `rules_version_id`, `computed_at`.

**`radar.market_snapshot`** — a saved slice, for reproducible comparison: `id`, `filters` (jsonb),
`mode` (`flow` / `stock`), `period_from`, `period_to`, `gate_version_id`, `dictionary_version_id`,
`result` (jsonb), `computed_at`. Two snapshots are comparable only when both version ids match
(ADR-0017).

**`radar.projection_state`** — `name` (`search_index`), `last_indexed_run_id`, `updated_at`. The
watermark is counted in runs, never in timestamps, because concurrent per-source commits make a
timestamp watermark silently lose rows (ADR-0007).

## `person` — personal data

**`person.person`** — `id`, `email`, `display_name`, `password_hash`, `created_at`. One row in v1.

**`person.intent`** — `id`, `person_id`, `name`, `criteria` (jsonb: region, work arrangement,
employment types, role families, languages), `profile_version_id`, `freshness_days`,
`source_selection` (`by_scope` / `explicit`), `last_reviewed_run_id`, `created_at`. Two rows from day
one: Bucharest onsite or hybrid, and remote from Romania (ADR-0015).

**`person.intent_board`** — `intent_id`, `board_id`, `mode` (`included` / `excluded`): explicit
overrides on top of scope matching.

**`person.delivery_channel`** — `id`, `person_id`, `kind` (`email` / `telegram`), `address`,
`verified_at`.

**`person.subscription`** — `id`, `intent_id`, `channel_id`, `min_score`, `max_age_days`, `mode`
(`digest` / `immediate`), `schedule`, `last_delivered_run_id`, `active`. Two thresholds, not one
(ADR-0016).

**`person.notification`** — the queue for non-derivable side effects (ADR-0007): `id`,
`subscription_id`, `dedup_key` (unique), `payload` (jsonb), `state` (`pending` / `sent` / `failed`),
`attempts`, `created_at`, `sent_at`. Claimed with `FOR UPDATE SKIP LOCKED`.

**`person.annotation`** — `id`, `person_id`, `posting_id`, `kind` (`score_term` /
`attribute_override` / `note`), `value`, `reason`, `created_at`. Human judgement that recomputation
must never overwrite (ADR-0010, ADR-0018), and the concrete reason the personal/market split pays
off: erasure removes these and leaves the market intact.

## Elasticsearch document

One document per **vacancy group**, not per posting, so market metrics are not inflated by duplicates.
Rebuilt from Postgres at any time (ADR-0007).

```
{
  "vacancy_id":          "...",
  "company":             { "id": "...", "name": "...", "normalised": "...", "country": "RO", "sector": "bank" },
  "title":               "Senior Java Developer (Java 21, GCP)",
  "title_normalised":    "senior java developer (java 21, gcp)",
  "city":                "Bucharest",
  "country":             "RO",
  "work_arrangement":    "hybrid",
  "remote_scope":        null,
  "employment_type":     "permanent",
  "seniority":           "senior",
  "role_family":         "backend",
  "role_stack":          "jvm",
  "language":            "en",
  "language_required":   [ { "language": "ro", "strength": "required" } ],

  "published_at":        "2026-09-01",
  "published_estimated": false,
  "first_observed_at":   "2026-09-02",
  "gone_at":             null,
  "presence":            "active",

  "skills":              [ "java", "spring", "kubernetes", "openshift", "kafka" ],
  "skills_in_title":     [ "java" ],
  "dictionary_version":  7,
  "gate_pass":           { "market_gate_version": 3, "passes": true },

  "scores":              [ { "profile_version": 12, "total": 36, "outcome": "scored" } ],
  "flags":               [ "incomplete_source" ],
  "source":              { "board_id": "...", "kind": "ats_feed", "declares_complete": false },
  "url":                 "https://...",
  "description":         "full text, analysed"
}
```

Why these fields and not others:

- `published_at`, `first_observed_at` and `gone_at` make both analytics modes pure aggregations:
  **flow** filters on `published_at`, **stock at a date** filters the life interval (ADR-0017).
- `skills` is a flat keyword array, so the vacancy metric is a `terms` aggregation and the company
  metric is the same aggregation with a `cardinality` sub-aggregation on `company.id` — the two
  metrics the analytics feature exists for.
- `scores` is a list keyed by profile version, so a profile change does not alter the document shape;
  re-indexing after a recompute takes seconds (ADR-0008).
- `description` is analysed with the analyser chosen by `language`, and it is the only field that
  needs highlighting.
- Comparing two slices uses `significant_terms` with one slice as background — the one capability
  here that Postgres does not offer out of the box, and therefore the honest justification for
  running a search engine at this volume (ADR-0017).
