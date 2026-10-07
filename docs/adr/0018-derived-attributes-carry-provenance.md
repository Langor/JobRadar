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

## Addendum, 2026-10-01: the attribute rules as built

The rules are one committed file, `rules/attributes.yml`, registered as an `attribute_precedence` rule set. Each
attribute takes candidates from its sources in its order of precedence — the provider's field, the title and
locations, the description — keeps every candidate, and makes the first that knows its value effective; a
contradiction in a stronger source, such as "Regular-Senior", is unknown and is not settled by a weaker one. The one
exception to "field first" is point 1's own example: a fixed term stated in the text outranks a provider's full-time.

**City and country are attributes**, and several values of one may be effective at once, as for the remote scope and
the language requirement: a posting in three cities of two countries holds all of them. This closes, for the city, the
open question of normalised fields without a version; `posting_content.city_normalised` is not used. Places are a
short list of Romanian cities with the ways postings write them; countries are known by their English names, with the
extra spellings of Romania listed. Three-letter codes are not read as countries in text, since "and" is Andorra's.

**A remote region names the countries it opens a posting to**, "EMEA" and "Europe" opening it to Romania, so a reader
can tell "open to Romania" without knowing what EMEA covers. Unknown never excludes: the report sends a vacancy whose
seniority, role family or role stack is unknown to "needs a look", and its work arrangement only for an intent that
wants nothing but remote work, since for one that takes an office in its city a posting in that city is wanted
whatever its arrangement.

## Addendum, 2026-10-02: what calibration on real reports changed

The first reports sent many good vacancies to "needs a look", and some for want of reading what was there:

- **A place abroad was unknown.** Places now include the cities abroad the archive's postings name, countries the
  spellings the platform's English list lacks ("Czech Republic", "Österreich", "Korea") and regions that name their
  country ("Flanders", "Silesia"); and where neither the locations nor the title name a place, the page's address is
  read, with low confidence. "Country unknown" in the Bucharest intent fell from 78 to 4.
- **The stack ignored the skills found.** A description's stack was read from stack words mentioned three times, which
  "Java" and "Spring Boot" once each never reached. It is now read from the dictionary's skills: each stack names a
  category of them, and the stack whose skills a posting asks for clearly more than any other's is its stack, low
  confidence; a backend stack asked for enough leaves the frontend skills beside it out of the comparison.
- **Years of experience counted a company's age.** The most years anywhere in the text decided, and "nearly 80 years of
  history" hid "5+ years of experience". Only a sentence that names experience counts now, within the ranges the rules
  give a level to. Most postings with no level are an aggregator's, which carries no description at all; that waits for
  cross-source linking.
- **The language a posting was written in was never read.** It is now: the language whose commonest function words make
  the largest share of the description, by a clear lead, is a language the posting requires — a Czech text is for
  Czech speakers. Too few words, two close languages or a text partly in English is unknown, which never excludes. An
  intent excludes a vacancy requiring a language outside its own, which it already declared and nothing read.

Together with three adapters fixed (ADR-0021 addendum of 2026-10-02), the Bucharest intent went from 36 matches and
298 to look at to 42 and 196, the remote one from 18 and 275 to 22 and 134.

## Addendum, 2026-10-05: the title first, a board's default last

The work arrangement was read field first, then the title, then the description. On boards of many employers that put
the board's default first: peviitor.ro and hipo.ro state "on-site" for postings that say nothing (35 of 36 linked copies
were hybrid or remote at the employer), so a copy without a twin titled "Java Developer - Full Remote" was placed as an
office job. The owner settled the order: **the title, then what the posting's own page says, then the board's field;
unknown only when none of them says anything.**

The order is data in the attribute rules (`work-arrangements.precedence`), so changing it is a new rules version and
every arrangement is derived again:

- on an employer's own board: title, field, description — the employer's field is its own word;
- on a board of many employers whose field says its default, "on-site": title, description, field — the description
  there is the posting's, or the page its link leads to (ADR-0026), and the default comes last, used only when nothing
  else speaks. A board of many employers whose field says anything else — a remote board's "remote" — is taken at its
  word in the employer's order: the owner's rule of 30 September was that an aggregator's value counts except its
  default "on-site", and the first rebuild showed why. With the description first there, a remote board's copies read
  "Virtual Onsite" interviews, "on-site locations" with lunches and "hybrid events" as their arrangement.

The same rebuild showed the description's bare "hybrid" reading "hybrid cloud", "Apigee Hybrid" and "hybrid delivery
models". The word stays, since "Hybrid way of working" and "flexibel, hybrid, mobil" are the real thing as often, and the
rules gain `not-arrangements`: phrases read as if absent. "Hybrid or remote" offers both and so decides nothing. Against
the rules of package 7, on the archive of run 7: 33 copies whose aggregator said "on-site" read hybrid or remote from
their title or description, 34 employers' postings titled remote are remote, and 17 hybrids read from a cloud are
unknown.

Inside a vacancy group nothing changes: an aggregator's "on-site" still fills no unknown of the employer's own posting
(ADR-0004 addendum of 2026-10-05), where the employer has said nothing and the default says even less.

## Addendum, 2026-10-07: Spanish read by its own words

A Spanish posting on a remote board — "100% en español … remota desde LATAM" — reached the remote digest: its board
called it open worldwide, and the language it is written in was not read, so the profile's exclusion of Spanish never
applied (unknown never excludes). Spanish's most frequent words, de, en, la and un, are Romanian's, French's and
Portuguese's too and are left out of its list, so its share stayed at 7.6% against the 8% a language needs. The list
gains words only Spanish uses — buscamos, ofrecemos, equipo, experiencia, trabajo, requisitos, muy, pero and a few
more. Over the 7,386 active postings with a description, that reads this posting as Spanish and changes two others: an
ING Madrid and a Hootsuite Mexico City posting, each English followed by the whole text in Spanish, are no longer read
as English alone. Nothing is read as English or Russian that was not.

The owner's measure for language detection, stated that day: an English or Russian posting not read as such, or another
read as English or Russian, is the error that matters; a posting in another language left unread is not. Counting a
word shared by several languages for each of them, split between them, is the next step (docs/design/deferred.md).