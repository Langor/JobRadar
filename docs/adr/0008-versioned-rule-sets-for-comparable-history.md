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

## Addendum, 2026-09-30: what the hash covers, and what registers

**The hash covers meaning, not bytes.** A rule set is written as canonical JSON — every object's keys sorted, no
insignificant whitespace, absent fields left out — and `content_hash` is the SHA-256 of that text, which is also
what `content` stores. Lists keep their order, because some are ordered by meaning (derivation patterns will be);
a list whose order means nothing, such as the aliases of a skill or the core skills of a profile, is sorted by
the rule set itself before it is hashed. Reformatting a file, reordering its keys or rewriting it as JSON
registers no new version; changing a weight does.

**What registers on startup.** The skill dictionary and the market gate come from committed files on the
classpath; the scoring profiles come from the private scoring profile file, where each profile is a version of
its own, so an intent names its profile and follows that profile's latest version. Normalisation rules and
attribute precedence are not registered until interpretation reads them: a version nothing uses would only look
like history. How the files are found, read and checked is in docs/design/configuration.md.

## Addendum, 2026-10-02: the attribute rules version names its dictionary

The attribute rules read a role stack from the skills the dictionary finds (ADR-0018 addendum of 2026-10-02), and
attributes are stored once per content version and attribute rules version. So the version registered for the
attribute rules is the hash of the rules file together with the hash of the dictionary it reads: a new dictionary is
new attribute rules, and a rebuild derives the attributes again. The price is that every dictionary edit re-derives
every attribute, which takes seconds.

## Addendum, 2026-11-11: two layers are kept, the older ones go

Results of earlier versions stay so that versions can be compared. Nothing said for how long, and every edit of the
rules or the dictionary adds a layer: on 11 November `radar.attribute` held thirteen layers in 293 MB of an 830 MB
database, twelve of them retired, and the scores as many. The deployment's disk is small, and
what is compared in practice is a change of rules with what it replaced.

Decided, with the owner's say on 11 November:

- **The layers in force and the ones before them are kept; older ones are removed** once a run or a rebuild has
  interpreted, linked and so no longer needs anything else (`RetiredLayers`). Attributes go by their rules version,
  skill mentions by their dictionary version, and a score when any of its three versions is retired.
- **"Before" is by registration, among the versions that still have rows.** The layer in force is kept by name: a
  rule file put back as it was is found again by its hash under its old, lower number, and must not be taken for the
  oldest. A profile's previous version is the latest other version carrying the same profile name.
- **Rule set versions themselves are never removed.** A saved market slice names its versions, and the content of a
  retired version is what would compute its layer again.
- **Everything removed is derivable**: a layer is a function of content and versions (invariant 6 for scores), and
  manual annotations live in `person` and are untouched (invariant 7).

Removing rows returns their space to the table, not to the disk; the first pruning of an old database is followed by
one `VACUUM FULL` by hand. From then on the tables stay at two layers.
