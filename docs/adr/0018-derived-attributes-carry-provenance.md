# ADR-0018. Derived attributes carry provenance and confidence; ambiguity yields unknown

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0008, ADR-0010, ADR-0017

## Context

Exclusion (ADR-0010) and the market gate (ADR-0017) both rest on derived attributes: role family, role
stack, seniority, work arrangement, employment type, language requirements. The same attribute arrives
from three sources of very different reliability — a provider's structural field (`workplaceType` in
Lever, `employmentType` in Ashby, `typeOfEmployment` in SmartRecruiters, `seniority` in Personio),
schema.org markup, or inference from free text.

Collapsing all three into a single enum discards the only information that makes a wrong filter
debuggable. A probabilistic model with all candidates weighted needs calibration data that does not
exist and complicates every filter.

## Decision

An attribute is a value plus its provenance (provider field, page markup, text inference, manual
override) plus a confidence flag.

1. **Source precedence is declared per attribute in versioned configuration.** A blanket rule
   "structural field beats text" is wrong: Workday reports `FULL_TIME` for a twelve-month contract, and
   there the text is more reliable. Conflicts are recorded and visible, not silently resolved.
2. **A manual override outranks everything** and survives recomputation, like the manual score term in
   ADR-0010.
3. **Ambiguity yields `unknown`, and `unknown` never causes a hard exclusion.** Such a vacancy goes to a
   "needs a human look" bucket, like a vacancy with no publication date. A false `junior` silently
   removes something worth reading, which costs more than an extra row.
4. **Work arrangement is two values, not one:** the mode (onsite, hybrid, remote) and the geography the
   remote permission covers. Without the second, the prototype's defect returns, where "Remote - US"
   passed a "remote" filter. With two intents (ADR-0015), one of which is entirely "remote within
   Romania", the distinction is mandatory.
5. **Employment type has four values plus unknown:** permanent employment, fixed-term employment, B2B
   contract, internship. Fixed-term and B2B are different things, and the fixed-term bonus applies only
   to the first.
6. **Seniority: intern, junior, mid, senior, lead/staff, principal/architect, unknown.** The observed
   data shows why unknown is required: "Regular-Senior Java Developer" at Luxoft, "Senior Associate" at
   Tremend (a consulting grade, not a level), "Software Engineer II" elsewhere. Derivation rules are
   ordered patterns in versioned configuration, and contradictory matches produce unknown rather than
   first-match-wins.

## Consequences

Positive:

- Every filter decision can be explained down to the field or phrase it came from, which is what makes
  the vacancy card honest.
- Cheap sources of truth are used where they are reliable, and overridden where they are known to lie.
- The dangerous failure mode — silently dropping a relevant vacancy — is designed out by making unknown
  non-exclusionary.

Negative, accepted:

- Three columns per attribute instead of one, and one more versioned rule set (precedence and derivation
  patterns).
- The "needs a human look" bucket will be non-empty every week, which is honest but is still work for
  the reader.

## Addendum, 2026-09-29: a manual override lives with the person who made it

The first data model recorded a manual override twice: as `manual` provenance in `radar.attribute`, and
as an `attribute_override` annotation in `person.annotation`. The schema keeps only the second.

- **An override is authored.** Point 2 above wants it to outrank everything and survive recomputation;
  ADR-0010 wants human judgement kept with its author, date and reason. An author makes it personal
  data, so it belongs in `person` (invariant 14), and erasing the author removes it.
- **Invariant 7 becomes structural.** Recomputation writes to `radar` only, so it cannot overwrite what
  it cannot reach, whatever a future bug in the recompute job does.
- **Market slices stay free of one reader's judgement.** ADR-0017 describes the market with "no tie to
  any particular CV"; an override that entered `radar` would enter every slice.

The effective value for a reader is therefore their override when one exists, and otherwise the
effective value in `radar`. `radar.attribute.provenance` is `provider_field`, `markup` or
`text_inference`, and an override accepts exactly the closed vocabularies `radar.attribute` accepts,
which a test inserts from one shared list.

## Addendum, 2026-09-30: role family and role stack are closed vocabularies

Scoring profiles and the market gate name role families and role stacks — "exclude frontend", "only the JVM
stack". A misspelt value in a rule set would match nothing and exclude silently, so both vocabularies are closed,
like seniority: role family is backend, fullstack, frontend, mobile, data, qa, devops, support, management, other
and unknown; role stack is jvm, scala, dotnet, cpp, python, javascript, go, php, ruby, other and unknown. `jvm`
means Java and Kotlin. A Scala-first role is its own stack: it runs on the JVM, but a profile that wants Java does
not want it. Enums mirror both, and a test inserts every constant into `radar.attribute` and `person.annotation`.
