# ADR-0010. Scoring runs over canonical skills and derived attributes, not substrings

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0005, ADR-0008

## Context

The prototype contains two different scoring models. One weights substrings, doubles a match found in
the title and has no cap. The other scores canonical skills — three points per core stack item, one
point per adjacent technology capped at six — plus bonuses and penalties, with the semantic modifiers
(legacy stack, niche platform, architect role, regular level, not-backend) assigned by hand after
reading each description.

The substring model has a documented defect in the author's own ranking: the top position is held
partly by description volume — 41 technologies mentioned versus 11 for Deutsche Bank — with an
explicit note that the list should not be read by score alone. The cap in the second model exists
precisely to fix that. A canonical skill dictionary is required for the market analytics anyway, so
substring weights would be a second parallel mechanism for the same job.

That settles the model. The open question was where the hand-assigned modifiers come from once nobody
reads every description.

Options considered: rules over already-extracted structures; free-form rules in configuration, i.e. a
small expression language; or continued manual labelling with system hints. An expression language is
the metamodel rejected in ADR-0001 — configuration errors become runtime errors and the thing under
test becomes an interpreter rather than the domain. Manual labelling does not scale to sixty sources.

## Decision

Scoring uses canonical skills and derived attributes. Modifiers are rules over those structures: a
legacy penalty when a skill from the legacy group is present (Struts, JSF, EJB, WebSphere, iBatis,
Ant, SVN); a niche-platform penalty when a platform from the list is present (Calypso, Murex,
Genesys); level penalties from the seniority attribute derived from the title; a not-backend penalty
from role markers (Spark, Flink, Storm). The lists are configuration; the rules are code.

Four decisions come with it:

1. **Exclusion is expressed through derived attributes, not substrings.** Not "the title contains
   junior" but "seniority is below target"; not "the text contains java" but "the role's stack is
   JVM". This removes an entire class of prototype defects at once: `java` inside "JavaScript",
   `scala` inside "Scalable", `contract` inside "contract testing", `remote` inside "Remote - US".
   It also removes a real false negative: the prototype dropped Worldline's "DevOps Engineer (Java,
   Spring, SQL)" on the substring `devops`, a posting the author deliberately kept in the shortlist.
2. **Every term carries its evidence:** which skill or attribute matched, through which alias, in the
   title or in the body. That is the required score breakdown and, at the same time, the content of
   the vacancy card. The cap is a term too: "nine adjacent found, six counted".
3. **Status is not part of the score.** The prototype's -12 for a withdrawn posting is removed: status
   is a filter and a column, not points. Otherwise a score stops being a function of content and
   profile, and ADR-0008 collapses.
4. **Manual annotation stays, in a narrow form:** a separate term with author, date and reason, which
   recomputation never overwrites. A human judgement such as "worth a look despite the score" is the
   most valuable information in the system and must survive a weight change. Keeping it separate from
   automatic terms is what keeps the computed score reproducible instead of a blend of machine and
   human.

## Consequences

Positive:

- Scores stop rewarding description length, which was the main complaint about the prototype's output.
- One extraction pass feeds both scoring and market analytics, instead of two parallel matchers.
- Every number is explainable down to the matched alias, which is exactly what the vacancy card needs.
- Word-boundary and attribute-level matching eliminates the known false positives and negatives.

Negative, accepted:

- Modifier logic lives in code, so a genuinely new modifier is a commit. Skill and platform lists stay
  in configuration, and those are what actually change week to week.
- Deriving seniority, role stack and employment type from text is itself a heuristic that needs its own
  tests and will be wrong sometimes; being wrong in an attribute is at least inspectable, unlike being
  wrong inside a substring match.

## Addendum, 2026-10-01: a score names the attribute rules it was computed under

Exclusions and terms read seniority, role family, role stack, city and employment type, which the attribute rules of
ADR-0018 derive. A score keyed by content, profile and dictionary alone would stay the same when those rules change,
which is the silent drift ADR-0008 exists to prevent. `radar.score` therefore also carries `attributes_version_id`, a
reference to an `attribute_precedence` rule set, and the four together are unique. Invariant 6 reads accordingly: a
score is a function of the content version and of the profile, dictionary and attribute rule versions, and of nothing
else — still never of presence or of a person.
