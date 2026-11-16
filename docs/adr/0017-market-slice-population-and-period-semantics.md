# ADR-0017. A market slice has its own gate; periods are measured as flow by default

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0008, ADR-0010, ADR-0015

## Context

Two ambiguities, both about the denominator of a frequency table.

**Population.** Taking every collected vacancy makes "Java 100%" meaningless, because .NET, frontend and
data-engineering postings enter the denominator. Taking the intent's own population imports personal
preferences — the Cluj relocation penalty, the French-language exclusion — into a picture that is
supposed to describe a market. The existing survey deliberately avoided that: "all domains,
English-language Java/Kotlin backend middle/senior in Romania, no tie to any particular CV".

**Period.** Two different questions sound alike: what the market demanded *at* a date (the set of
vacancies open then) versus what vacancies *published during* a period demanded. An evergreen posting
that hangs for six months enters every point-in-time snapshot and inflates its skills in all of them —
in the observed data, one AgileEngine position across five cities for four months. Flow counts it once,
in its own quarter.

## Decision

**Population: a market gate, separate from any scoring profile** — role family plus region — and it is a
versioned rule set exactly like the dictionary and the profile (ADR-0008), because the denominator
depends on it and therefore so does comparability.

**Period: flow by default** (vacancies published within the period) for period-over-period comparison,
with point-in-time stock available as an explicit mode.

Three supporting rules:

1. **Withdrawn and stale vacancies are included.** For a requirements profile, whether the ad is still
   open does not matter; whether the skill was demanded does.
2. **Two slices can only be compared when the market-gate version and dictionary version match.**
   Otherwise the comparison is flagged incomparable rather than performed silently.
3. **Significance threshold: a difference below five percentage points is noise**, with the sample-size
   caveat stated on the report. Both metrics — share of vacancies and share of companies — are always
   computed, because the divergence between them is itself informative: GCP was 35% of vacancies but
   only 20% of companies, which is one outsourcer rather than a market trend.

**Consequence for the search document.** For both modes to be answered by aggregations, the indexed
vacancy carries its life interval: publication date, first observation, and disappearance date (empty
while live). Stock at a date is then an interval filter; flow over a period is a publication-date
filter. No extra machinery.

This is also the one place where Elasticsearch does something Postgres does not offer out of the box:
comparing two slices with `significant_terms` — what is characteristic of Q3 against Q2 as background.
If the search engine is justified in this project, it is justified here, and the README should say so in
those terms rather than claiming a scale that does not exist.

## Consequences

Positive:

- Frequency figures mean what they appear to mean, because the denominator is stated and versioned.
- Period comparison is robust against long-hanging evergreen ads, which was the largest distortion
  visible in the manual survey.
- The company-level metric keeps a single large employer from dominating, which was the original reason
  for having two metrics.

Negative, accepted:

- A third versioned rule set to maintain, on top of the dictionary, normalisation rules and profiles.
- Flow answers "what is being asked for now" but not "what is out there in total"; the stock mode exists
  for the second question and users have to know which one they are reading. The report labels it.

## Addendum, 2026-10-08: lead roles and Russian postings

The owner widened what the gate counts: lead roles join middle and senior, and postings written in Russian join those
in English, since the owner works in either (`rules/market-gate.yml`). Principal and architect roles stay out. A posting
written in two languages, English or Russian one of them, reads as written in neither alone (ADR-0018 addendum of
2026-10-08) and passes as unknown, as before. Nothing computes a slice yet, so no figure changes; the gate's version
does, and every slice will name it.

## Addendum, 2026-11-11: the gate judges, and a slice counts what is certain

The gate now judges a vacancy (`MarketGate.judge`), and the index document holds the verdict with the gate's version.
Building it settled three things, with the owner's say on 11 November.

**A slice counts the vacancies that pass on what they state.** The gate lets an unknown pass (invariant 4), and that
stands: the verdict is "passes", with the attributes taken on trust named beside it. But counted in a denominator,
the unknowns are most of it: of the vacancies published in the thirty days to 11 November, 66 pass on what they
state, from 40 employers, and 245 pass in all, most of the difference being "Engineer" titles that name no stack.
"Java in 100% of vacancies" would mean nothing over those. So a vacancy is *certain* when it passes with nothing
unknown, a slice is computed over the certain ones, and it states how many more passed on trust. Nothing is
excluded from search, from a report or from a digest by this; it is the denominator of a frequency, and it is
stated.

**Place is read as the report reads it.** In a country of the gate, or remote and open to one, `worldwide` included.
A remote posting that does not say who may apply, and a posting abroad that does not say whether it is remote, are
unknown, not outside. A language counts against the gate when the posting is written in it or asks for it; a posting
whose language could not be told is unknown in that.

**A vacancy that states no publication date is placed by the day it was first seen**, the latest it can have been
published, and the document says the date is an estimate. Leaving such vacancies out of every flow would drop the
boards that state no dates from the market altogether.

A posting published once per language on one board is two postings and so two vacancies; the one outside the gate's
languages fails the gate, so a slice counts the position once. The general case stays in `deferred.md`.

## Addendum, 2026-11-11: the first slice, as built

**What is computed.** `MarketSlices.flow` asks the index (`MarketIndex`, answered by `radar.search.IndexCounts`) for
the certain vacancies published in the thirty days up to today and in the thirty before, and gives each skill its
share of vacancies and its share of employers. The employer is the name the vacancy shows, folded, not a company
id: a board of many employers has no company. Stock at a date is not built; the document carries what it needs.

**The comparison is the plain difference, and only where both periods can bear it.** With fewer than twenty
vacancies in either period no change is shown at all: one vacancy would move a share by five points. Where it is
shown, a difference below five points reads "noise" (rule 3). `significant_terms`, which this ADR names as the
honest reason to run a search engine at this volume, is not used yet: over 66 vacancies against 87 it would
describe the sample, not the market. It comes back when a quarter of data stands against another.

**Every slice computed is saved** to `radar.market_snapshot` with the versions of the gate and the dictionary, the
filter (`gate: certain`), the period and the figures: about three kilobytes a run. Nothing compares saved slices
yet; rule 2 holds for whoever does.

**The report's section** (`radar.scan.MarketSection`, before Coverage) states the denominator before any share:
the vacancies counted and their employers, the count of the period before, how many more passed on trust, how
many are placed by first sight. Then the twenty skills most asked for, and each intent's profile against these
vacancies: how many it scored and excluded, the median total, how many reach ten, twenty and thirty; the skills a
quarter of the market asks for that the profile gives no points, and the skills it gives points that fewer than
one in ten ask for. The slice reads nothing of a person; the section reads the intents and asks the index by
profile version (invariant 14).

**A report says nothing rather than something stale.** The section is computed only when this run wrote the index;
otherwise it says the search engine did not answer. The digest carries no market figures: the report is attached
to it.

## Addendum, 2026-11-16: a period that starts before collection did is compared with nothing

The first slices set the thirty days to the report beside the thirty before them, and the period before reached back
past the first run, of 30 September. A vacancy published before that day is in the archive only if it was still open
when the first run came. So of its first days that period holds the stock that had survived, not the flow: on
16 November it counted 108 vacancies against 58, and the report read "CI/CD +21" off two populations collected
differently. Rule 2 says two slices compare only under the same gate and dictionary; this is the same rule for how
the vacancies came to be known.

Decided, with the owner's say on 16 November:

- **A period before that starts earlier than collection is compared with nothing.** No change is shown for any
  skill, the count of that period is left out of the section's first line, and one line says why and names the day
  the comparison returns: the first day whose two periods both lie within collection, 28 November for thirty days.
  Rejected: keeping the column under a warning, which leaves the figures on the page to be read.
- **Where collection began is asked of the index,** as the day the earliest vacancy in it was first seen
  (`MarketIndex.collectedSince`): a slice is computed from the index alone, and that is the first day it can speak
  of. It is not written into a rule or a property, so a database begun on another day is right without an edit.
- **A saved slice says so too:** its result carries `collected_from` when its period before was not compared, so
  whoever reads saved slices back does not compare across that day either.

The period itself needs no such guard: its thirty days have lain within collection since 30 October.
