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
