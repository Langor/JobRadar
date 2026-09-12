# ADR-0009. Entities live in the database, rules live in versioned files

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0004, ADR-0008

## Context

Two candidate sources of truth for configuration: files (YAML, reloaded on start) or the database
(seeded from a file, then edited through an admin UI). The requirement asks for both at once —
YAML configuration editable without a rebuild, plus configuration editing as an authenticated admin
action — and adds a discovery procedure that determines an ATS provider and slug and "records it in
the configuration".

The question looks operational but has a modelling answer.

Companies and boards are referenced by vacancies, postings, observations, board health and run
history. They are entities with state and history, not settings. If a company exists only in a file,
deleting a line orphans accumulated vacancies, and the stable canonical identifier that ADR-0004
depends on is no longer guaranteed.

Rules — the skill dictionary, normalisation rules, scoring profiles — have no history of their own.
They have versions, which ADR-0008 already defined as content-hashed and self-registering.

## Decision

Split by meaning:

- **Where to look** — companies and boards — are entities in Postgres.
- **How to interpret** — dictionary, normalisation rules, scoring profiles — are versioned files.

Mechanics:

- **The company list file remains, as an import source rather than as truth.** It is imported
  idempotently by canonical identifier on startup: it inserts and updates, and never deletes. The
  familiar "edit the file, restart" workflow survives without orphaning history. The public repository
  carries an anonymised example; the real list is mounted and stays out of git.
- **Discovery writes to the database with two levels of confidence.** If a pattern matched *and the
  endpoint was probed and parsed*, it is accepted automatically. If the pattern matched but the probe
  failed or the response did not parse, discovery records a proposal with its evidence — which URL
  matched, what the endpoint answered — and a human confirms it with one action. This fixes a real
  defect of the prototype, where a matched slug was accepted without verification; a wrong slug
  produces the conclusion "this company is not hiring", which reads like a fact.
- **Admin actions in v1 are a short list:** trigger a run, confirm or reject a discovery proposal,
  disable or enable a board, trigger recomputation, rebuild the index. There is no CRUD over
  companies; the file import plays that role.
- **No public write endpoints.** All of the above is authenticated.

## Consequences

Positive:

- Foreign keys hold: accumulated history always has a parent, and renaming a company is a display
  change rather than an identity change.
- Discovery is usable at real scale. With 54 of 57 companies currently unresolved, a flow that
  requires hand-copying results into a file would simply never be completed.
- Configuration-as-code survives for the part that benefits from review and versioning, which is also
  the part a reader of the public repository can inspect.

Negative, accepted:

- Two places to look when answering "where does this setting come from"; the README must say which is
  which in one sentence.
- Import never deletes, so a company removed from the file stays in the database until explicitly
  disabled. That is the intended trade — silent deletion of history is worse.
- Admin scope stays narrow, so some changes still require editing a file and restarting.
