# ADR-0004. Identity is (source, external id); similarity only links, never merges destructively

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately

## Context

The requirement calls for de-duplication by a hash of normalised company, title and city, with
"the fresher and more complete one wins". Three different phenomena hide behind that one word:

1. **One posting observed many times.** Every run sees it again. This is identity.
2. **One position re-published in the same source under a new external id**, because closing and
   reopening a posting bumps it up the board. This is the common case, and it is what breaks age
   calculation and the "new since last report" section.
3. **One position visible in two sources.** In v1, with only company career APIs, this happens
   almost never: a mirrored Greenhouse US/EU board, a migration between ATS providers, or the same
   board configured twice.

The requirement describes case 3; case 2 is what actually hurts.

The deciding criterion is the asymmetry of errors. A false merge silently swallows a real vacancy
and leaves no trace to notice. A false split shows one extra row, which costs seconds of attention
at twenty to forty fresh vacancies per week.

The literal requirement fails that test against real data from the market survey: five Luxoft
postings titled "Senior Java Developer (Java 21, GCP)", "(Remote)", "(OpenShift, SAGA)",
"(MongoDB, GCP)" and "(Calypso / Murex)", all in Bucharest, collapse into one key once a
parenthetical tail is stripped — four positions disappear without a trace. Any title edit in the
ATS also produces a false "disappeared plus new" pair.

## Decision

**Identity of a posting is (source, external id).** Upserts key on it. Nothing else is identity.

A **similarity key** — normalised company, normalised title, normalised city — is computed and
indexed, but it is not identity. In v1 it has exactly one use: linking a new posting to a recently
disappeared posting of the same employer as a *continuation*.

Supporting rules:

- **Normalisation strips only known noise**, driven by a versioned list of patterns
  (`(m/f/d)`, `| Remote`, `- Bucharest`), not arbitrary bracketed text. "(Java 21, GCP)" stays part
  of the title, so the five Luxoft postings stay five.
- **Grouping never merges destructively.** A group keeps all its postings; the vacancy view is
  assembled by field preference — freshest non-empty value, longest description — so a wrong link
  is reversible, costs no data, and the card shows which postings the view was assembled from.
- **Age is counted from the earliest posting in the group.** Otherwise a re-published posting looks
  permanently fresh and never qualifies for the evergreen rule "unchanged for M days".
- **Cross-source linking is not implemented in v1.** The similarity key is the seam for it; a second
  source for one position arrives together with aggregator sources.

## Consequences

Positive:

- Errors fail loudly and cheaply: a duplicate row is visible, a swallowed vacancy would not be.
- Re-publishing does not pollute the "new" section, and evergreen detection sees real age.
- The de-duplication requirement is satisfied in the direction that matters now, with the seam for
  the rest documented rather than speculatively built.

Negative, accepted:

- Genuinely duplicated positions across two boards of the same employer will show twice until
  cross-source linking exists.
- Two identities coexist in the model — posting and vacancy view — which costs one level of
  indirection in queries and in the UI.

Deferrable without migration: continuation linking itself. The similarity key can be computed and
stored while linking stays off, since identity does not change either way.
