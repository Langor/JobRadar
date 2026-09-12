# ADR-0008. Dictionaries, normalisation rules and scoring profiles are immutable versions

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Covers: skill dictionary, normalisation rules, scoring profiles (one mechanism for all three)

## Context

Three sets of reference rules drive interpretation: the skill dictionary (synonyms, hierarchy such
as OpenShift counting towards Kubernetes, categories), the normalisation rules (noise tails in
titles, legal suffixes, city map), and the scoring profile (gate, exclusions, core stack, adjacent
technologies with a cap, bonuses, penalties).

A score and an extracted skill set are functions of three arguments: the content version, the
dictionary version and the profile version. If any argument changes silently, historical results stop
being comparable — and comparing periods is a headline feature.

This is not hypothetical. The existing market survey draws a substantive conclusion from comparing
two runs — "Kotlin fell from 40% to 15%, which was a sampling error of the first run, not a market
move". That conclusion is only valid if both figures were computed with the same dictionary.

Options considered: recompute in place and keep only the latest result; immutable rule versions with
results bound to a version; or keep no results at all and compute scores on read. The last makes
"why did the June report say 46" unanswerable. The first makes every weight tweak silently rewrite
history.

One mechanism is used for all three rule sets deliberately: two mechanisms for the same concern would
be worse than either.

## Decision

Rule sets are immutable versions, and every derived result references the versions it was computed
with.

- **A version registers itself.** On startup the application hashes the active configuration and
  finds or creates the matching version. There is no separate release ritual, and the file stays the
  source of the rules.
- **Recomputation on a version change is a routine operation, not a migration.** Thousands of
  vacancies, skill extraction plus scoring, is seconds of work. It runs as a job, its progress is
  visible, and it does not block collection.
- **Results computed with earlier versions are neither deleted nor recomputed.** The active version is
  the working layer; earlier versions are history.
- **A market slice is filters plus a dictionary version.** Comparing two slices computed with
  different dictionary versions is either flagged as incomparable or recomputed on one version. A
  silent comparison is exactly the error being guarded against.
- **Reports state the profile version**, otherwise the number 46 means nothing.
- **Normalisation has an extra subtlety:** the similarity key of ADR-0004 depends on its rules. When
  the rules change the key is recomputed, but continuation links already established are not
  dissolved — they are recorded facts, not consequences of current rules. Otherwise editing the list
  of noise tails would rewrite grouping history.

Editing configuration through the admin UI is not in v1: edit the file and reload.

## Consequences

Positive:

- Any number in any old report can be explained, because the rules that produced it still exist.
- Period-over-period comparison is trustworthy, which is the point of accumulating history.
- Weight tuning becomes safe and therefore frequent — the tool stays usable without corrupting its
  own analytics.

Negative, accepted:

- Two extra references in the data model and a recompute job.
- Discipline: a configuration edit is an event, not a settings tweak. Editing a file and forgetting to
  recompute leaves the active layer stale until the next run.
- Storage grows with each version's results. At this volume, negligible; pruning old result layers is
  deferred alongside snapshot retention.
