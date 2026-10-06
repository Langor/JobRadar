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

## Addendum, 2026-10-05: cross-source linking as built

Boards of many employers (ADR-0024) made case 3 the common one: on the 2 October archive peviitor.ro held 297 postings,
none with a description or a date, a third of them copies of postings a connected employer board carries; hipo.ro
copied ING, Allianz, Vodafone and Societe Generale whole; Himalayas sent a copy of an NTT posting to the digest as fresh,
its own date a month later than the employer's. The similarity key this ADR names was a column no code wrote.

**The key.** Under the `normalisation` rule set (`rules/normalisation.yml`, registered like every rule set, ADR-0008),
a posting's similarity key is its employer and its title, both normalised. The employer is the board's company; on a
board of many employers, the company whose name — the one it is shown under, or one it goes by (`also-known-as` in
companies.yml) — the posting's employer matches once folded and stripped of its legal form; else that folded name
itself. Matching names is whole names only: "Deutsche Bank" never matches "DEUTSCHE BAHN CARGO ROMANIA S.R.L.". The title
loses only the noise the rules list — gender marks, an arrangement in brackets or after a dash, a board's reference, the
Romanian place and the department one employer appends — so the five Luxoft titles above stay five. The city is not in
the key; a link asks that the places not contradict.

**Two kinds of evidence**, strongest first, each recorded as a `cross_source` link with what it rests on:

1. *An address.* A posting of a board of many employers whose link holds another board's posting identifier, whole —
   delimited, never a part of a longer one — on the same host, or on another host of the same domain when the
   identifier is ten characters or more, long enough not to repeat across the tenants of one hosted service. An address
   holding two postings' identifiers links neither. The employer's name plays no part: peviitor.ro labels four Deutsche
   Bank postings "DEUTSCHE BAHN CARGO", and their addresses link them to Deutsche Bank's.
2. *A likeness.* Two postings with one key on two boards that have **exactly one** active posting with that key each,
   in places that agree or that one of them does not state. Endava's nine "Senior Java Developer" on its own board and
   nine on peviitor.ro are nine positions or fewer, and pairing them would be guessing: they stay apart, one row each
   (the asymmetry of errors above).

**A group never holds two postings of one board**; a link that would make one is not recorded. Linking runs once every
board of a run, or of a rebuild, has been read, as a transaction of its own. Links are facts and stay when a posting
goes or the rules change; groups are their projection, recomputed each time, each keeping the group its earliest
posting had, and a group left empty is removed. No posting changes by being grouped (invariant 8).

**The vacancy view** assembled from a group:

- *The leading posting* is the employer's own, else the best described; its content and its score are the vacancy's,
  so a score remains a function of a content version (invariant 6).
- *An unknown is filled* from another posting of the group: arrangement, place, employment type, role family. Level and
  stack are not, because the profile's exclusions by level and stack were computed with the leading posting's score, and
  a level read elsewhere would carry a vacancy past an exclusion it never met; the language is not, because a copy's
  language is the copy's. Nor is an aggregator's "on-site": of the 36 linked copies on boards of many employers that
  said on-site and whose employer stated an arrangement, 35 were hybrid or remote there; it is a default, no evidence,
  and taking it would send a remote position out of a remote search. The report says where a filled value was read.
- *The date* is the earliest the employer's own postings state (ADR-0024 point 5); without one, the earliest a copy
  states, unless it is later than the vacancy was first seen — a board that stamps each page with the day it serves it
  would otherwise make an old vacancy new. The age counts from the group's earliest posting, as above.
- *Presence*: the vacancy is gone when its postings on complete listings are gone, whatever a copy on an incomplete
  listing still shows; a group with no posting on a complete listing is there while any posting is. The copies' own
  presence is untouched (invariant 3). Its changes are its leading posting's.
- The card names the other sources: "also on: peviitor.ro, hipo.ro".

The first linking, a rebuild of the 5 October archive: 64 links by address, 96 by likeness; 145 groups of two postings
and five of three. Every likeness was read through by hand; one is doubtful, a manager's role an employer lists as (Hybrid)
while a remote board lists it as (Remote), which may be two openings.

Rejected:

- *Agreement of arrangements as a condition of a likeness.* Aggregators' arrangements are too often wrong: it would
  have refused 31 of the 96 likenesses, nearly all of them right by every other sign.
- *Names learned from address links.* An address that links an aggregator's legal name to a company's posting does
  prove the name, but a list the owner keeps is visible and correctable; the import refuses a name two companies go by.
- *Linking many-to-many by title and city*, which the Endava case refutes.

Still not built: continuation links (case 2), and undoing a wrong link other than by deleting its row, after which the
next run regroups (docs/design/deferred.md).

## Addendum, 2026-10-05 (package 8): identifiers, titles that contradict, and continuations

**An identifier a page states is evidence across hosts.** careers.ing.com's markup states each posting's requisition,
`REQ-10117860`, and the same number is in every address of ING's Workday tenant and in the links peviitor.ro gives to
it. The address rule could not see it: the hosts differ, and careers.ing.com's own identifier is another number. So a
posting keeps the identifier its page states (`radar.posting.stated_identifier`, never part of a content version), and
a posting of the same employer on another board whose address or identifier holds it whole is the same position — when
the identifier is long enough to be unique (ten characters) and one board has exactly one posting holding it: an ATS
that lists a requisition once per city, as `REQ-10121972` and `REQ-10121972-1`, links neither. This is also how a board
of an employer would join another board of the same employer. ING's Workday tenant, added beside careers.ing.com, offers
no country facet to narrow its search to Romania and was disabled; the requisitions careers.ing.com states are enough.
The first rebuild found no such link at first, for a reason worth keeping: peviitor.ro lists one ING position twice —
once by its careers site, once by its ATS — and the first copy was already in the careers posting's group, so "never
two postings of one board" refused the second. On an address or an identifier, two copies on one board of many
employers may now share a group; an employer's own board never repeats in one, and a likeness never joins a repeat.

**Titles that name contradicting arrangements are not alike.** CrowdStrike's "(Hybrid, Bucharest)" on its own board and
"(Remote, ROU)" on Himalayas were linked by likeness; an employer that posts one role in two arrangements posts two
positions. Where the postings alike under one key name more than one arrangement in their titles, none of them is
linked by likeness — a third title naming none could be a copy of either. The undoing of a wrong link by hand, and a
recorded "not one position", wait for the first wrong link this rule does not catch.

**Case 2 is built: a posting published again continues the one it replaces.** On a board whose listing is complete, a
posting its latest complete listing went without, and one alike under the same key that first appeared after it was
last listed, within fourteen days, are one vacancy — only where the key has exactly one of each on the board, and
neither continues another already. The link is `continuation`, from the later to the earlier. It is the one exception to
"a group never holds two postings of one board", and it holds only while one of the two is away: if the earlier comes
back, the board lists both, and they are two positions again. The vacancy is as old as its first posting and is not
delivered again (ADR-0016 addendum of 2026-10-05), and the report does not list the earlier posting as "also on" its
own board. Boards whose listing is never evidence of absence have no continuations: they cannot say a posting left.
