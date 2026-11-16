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
## Addendum, 2026-10-08: calibration for what the owner needs to see

The owner's rule for package 9: getting into the main selection comes first; a vacancy whose role, stack or level is
read with low confidence, or not at all, is a match when its score is high, and "needs a look" keeps only the hardest
cases (the placement is ADR-0016's addendum of the same day). Of the 164 vacancies the Bucharest intent asked a look at
under run 10's rules, 111 had an unknown role and 114 an unknown stack — half of them not software at all (civil,
structural and HVAC engineers, security and requirements engineers) — and 87 an unknown level, 30 of them copies with no
description. The rules now read:

- **A software engineer's title is backend.** A title that names a software engineer and no family — "Software
  Engineer", "Software Development Engineer II", "Programmer" (`software-titles`) — is backend, unless the posting is
  plainly built in a frontend stack. A bare "Engineer" or "Developer" is not one: a business developer sells. Engineers of
  buildings, machines, hardware and security, and requirements engineers, are `other`; DevSecOps is `devops`.
- **The only stack a posting names is its stack.** The `go`, `cpp`, `php`, `ruby` and `scala` categories hold one skill
  each and could never reach the minimum of two, so a posting naming Python and Go was unknown forever. A stack whose
  skills are the only ones a posting names is now its stack, low confidence, however few; several stacks still need the
  minimum and a clear lead. A role family is read from the description by the same rule, but frontend only by the strict
  one, since it excludes.
- **Years in Russian.** "Опыт … от 3 до 5 лет" reads as the years an English sentence does; the levels by years were
  already the owner's (from two to four mid, from five senior).
- **Words shared by languages are split between them.** A word several written-in lists hold counts for each, divided
  among them, so the lists hold the shared words again (de, la, a, in, и, на). The share a language needs fell from 8% to
  6%, measured on the archive. Russian is listed with Ukrainian, Bulgarian and Serbian beside it, so none of them is read
  as Russian: the archive's Bulgarian postings read as Bulgarian, its Ukrainian one as Ukrainian.
- **A bilingual posting is set apart for neither language** (the owner's decision of the same day). A text partly in
  English or Russian — 5% of its words, counted by the words only they use — and partly in another is written in neither
  alone, either way round; only a requirement it states excludes. Counting by their own words keeps a Bulgarian text from
  being partly Russian for "и" and "на"; a lower share took Spanish and French postings with a few English terms for
  bilingual ones.
- **A remote posting's reach is read from its description**, beside words about the candidate or the role: "remote from
  LATAM", "must be based in Romania", "US only", "candidates located in", "authorized to work in", "удаленно из Европы".
  Never a bare "based in" — "staff based in the U.S.", "UK/US based clients" — never in a sentence about who may not
  apply or must move ("will need to relocate", "are excluded from"), and never as an aside in brackets ("401k match (US
  only)"); the first rebuild lost three good matches to each of the first kinds. "US" is read only as written. The
  description's reach replaces a board's "Worldwide" or its silence; a country among the locations is where the employer
  sits, so the description adds to it; a board and a description naming places with nothing in common are unknown, and
  the vacancy asks for a look. New regions `latam`, `north-america` and `apac` open nothing to Romania.
- **Russian words** for the work arrangement (удаленно, гибридный формат, работа в офисе), Europe, Romania and Serbia,
  so a Serbian employer's posting open to the EU reads as one.

Against run 10's rules, on the same archive, over 7,386 active postings with a description: no English posting is read
as another language and none in another language as English or Russian; 24 postings in English and another language are
no longer read as English alone, 4 English ones are read for the first time, 9 Czech ones gain their language and 8
lose it. Of the 37 active postings whose description now sets or doubts the reach, the two software roles narrowed away
from Romania say "remote and based in Latin America" and "must be authorized to work in the United States".

## Addendum, 2026-11-16: the engineers of other trades, word by word

In run 35 the Bucharest intent asked for a look at 50 vacancies, 34 of them with the role and the stack both unknown:
power, cooling and aerospace engineers, technicians, presales, administrators of one product or another. "Engineer"
is a noun of a software title, so such a title is neither a software role nor plainly another kind, and unknown never
excludes (invariant 4). Across the archive 760 postings stood so, 495 of them active.

Decided:

- **The role's noun is added, not the field's name.** "Stress engineer", "commissioning", "surveyor", "technician",
  "presales" are `other`; "NOC" and "sysops" are devops; "Power BI", "Tableau", "DWH" are data; "software development"
  joins the software titles. "Aerospace", "manufacturing" and "power systems" are not added: a word of a family
  outranks a stack in the title, so the name of a field would take a "Java Developer, Manufacturing Systems" with it.
- **Every word was tried on every title of the archive before it was written,** 15,551 of them, by a script that
  mirrors the rule, and the moves were read. Five words were dropped for what they moved: "solutions engineer",
  "operations engineer", "MuleSoft", "MarTech" and the words of identity management each took a role the description
  had read as a backend one, two of them on the JVM. "Sophis" was dropped because its developers write C#, so the
  title names a software role after all. With the words kept, 96 unknown titles become
  `other`, 14 devops, 10 data and 28 software titles; nine postings read as backend from their description move, none
  of them on the JVM: Power BI and data warehouse engineers, mainframe engineers, a PLC engineer, a VoIP operator.
- **The architects stay unknown** (the owner's decision of 16 November): solution, enterprise, security and cloud
  architects are 219 of the 760, and whether such a role is of interest is the reader's to say, not a rule's.

### A language in the title outranks a word of `other`

Trying the words showed what the order of 8 October already cost. The first family whose word the title holds wins,
`other` among them, so "Senior SAP CAP Java Developer" and "Senior Java & SAP Commerce Engineer" were `other` by
"SAP" and excluded by their role: seven postings of the archive, all on the JVM, none of them ever shown.

Decided, by the owner on 16 November:

- **A language the title names outranks the word of a family listed under `language-outranks`,** which holds
  `other` alone. Such a word says what a role stands beside, a product or a trade; the language says what it builds
  in. The word is kept as a candidate beside the value, so the conflict stays visible (§1).
- **The other families keep their place:** a "Data Engineer (Java)" is data and a "DevOps Engineer (Java, Spring)"
  devops, as decided on 8 October. There the word names the work itself.
- **Only a language family counts.** A frontend stack alone decides nothing, as before, and the stack `other` is no
  language: an "SAP ABAP Developer" stays `other`.
- **It is data,** in `attributes.yml`, so the rules' version moves and every attribute is derived again.

On the archive it moves nine postings and no more: the seven above, a "Technical Business Analyst with .NET
Background" and a security analyst with Python in the title, both now backend roles of stacks no intent asks for.
That cost is accepted: an extra row of another stack is excluded by its stack, a JVM role lost to a word was not
seen at all.

### What the rebuilds showed

Two rebuilds on 16 November, the first with the words and the text of ADR-0021's addendum of that day, the second
with the order of this section, each compared with the layer before it.

- **Bucharest asks for a look at 32 vacancies where it asked at 50,** and has 30 matches where it had 27. The
  engineers of other trades and the data roles are excluded by their role, two software roles became matches by
  their text, and five postings come into the section that were excluded for an introduction in Romanian.
- **The remote intent asks at 24 where it asked at 26.**
- **The market gate is certain of 59 vacancies where it was of 58, and takes 131 on trust where it took 165.** The
  postings it could not place by role family fell from 71 to 39.
- **The language in the title, in the second rebuild, moved one vacancy of the reports:** a "Senior SAP CAP Java
  Developer" is shown to the remote intent, undated, with a score of 3, where its role excluded it. The other six
  of the seven are older than the intents' freshness. The gate takes 132 on trust.
