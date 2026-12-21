# ADR-0026. Following a copy's link to its own page, on hosts no board declares

- Status: accepted
- Date: 2026-10-05
- Decision made: deliberately, with the owner (package 8)
- Follows: ADR-0002, ADR-0003, ADR-0005, ADR-0013, ADR-0021, ADR-0024

## Context

Boards of many employers (ADR-0024) bring postings no employer's board carries, and linking (ADR-0004 addendum of
2026-10-05) joins the ones an employer's board does. What is left is the copies without a twin, and they are the weakest
rows of every report. In the archive of run 7:

| Board | Copies without a twin | Without a description | Without a date |
|---|---|---|---|
| peviitor.ro | 201 | 201 | 201 |
| hipo.ro | 498 | 72 | 0, but its date is the day it served the page |
| RemoteOK | 104 | 0 | 0 |

A copy without a description has no level, no stack and no language to read, so it waits in "Needs a look"; one without
a date waits under "date unknown". And none of them ever goes: these listings are never evidence of absence
(ADR-0024 point 4), so a copy stays until the freshness window drops it, whatever happened to the position.

Each copy names the page it came from. peviitor.ro's 201 point at 50 hosts: employers' own career sites
(SoftServe, Luxoft, EPAM, HCLTech), employers' ATS tenants (ING's and Thales' Workday, SmartRecruiters, Greenhouse,
Lever), and other boards (undelucram.ro, bestjobs.eu, hipo.ro). Many of those pages carry schema.org `JobPosting`, the
markup the sitemap reader already reads (ADR-0021). And ADR-0005 rule 3 has waited since the first ADRs for exactly
this: a copy's own page, read, is the targeted check that tells a closed posting from an open one.

The open question was the hosts. Every request so far went to a host a person declared as a board, with its terms read
and its robots.txt known. A link leads anywhere.

## Decision

**1. After the boards of a run are read, the links of copies are followed to their own pages.** A copy is followed when
a report would show it, with no twin, on a board of many employers whose listing is never evidence of absence, and when
it has a link. One hop: the page the copy names, never a link found on that page. LinkedIn is never followed (ADR-0013
point 7), and the configuration can name hosts never to follow (`jobradar.following.disabled-hosts`).

**2. A host no board declares is read as a source of its own**, registered on first use: `page:` and the host, with
`origin = followed` in `harvest.source`. Its robots.txt verdict, its health and its attempts are its own — a refusal
by one employer's site is never written on the board whose copy led there. Everything ADR-0013 asks of any request
holds: robots.txt per host, its `Crawl-delay` a floor; one request at a time per host, a second apart by default; the
same honest User-Agent; no headless browser. Hosts are read side by side, each at its own pace.

**3. Within bounds, in an order.** At most 400 pages a run and 80 of one host, so a backlog spreads over runs and one slow
host does not hold one. A page checked is left alone for three days. Pages never read go first, the newest copies
first; then the ones checked longest ago.

**4. A page with markup describes its copy, once the copy has nothing better.** The generic schema.org reader is the only
reader; a page without the markup describes nothing. What the page says is added to the copy's content: its
description, date, employer — as the employer names itself, since a board's name for it can be wrong — and its fields
over the copy's. The title stays the board's, so the copy is still compared by what its board calls it, and so do the
places unless the board named none. This is done when the copy has no description of its own, or has the one a page
gave it; a board that describes its postings (RemoteOK, most of hipo.ro) keeps its own words, and the page is only its
check. A board whose entries only summarise a page elsewhere (peviitor.ro) gives its summaries as provisional, so a
later read of its listing never replaces what the page described.

**5. Every read is a targeted check (ADR-0005 rule 3)**, recorded in `radar.posting_check`:

| What the page answered | Verdict | What it proves |
|---|---|---|
| Markup describing the posting | `described` | It is there |
| 404 or 410 | `absent` | It is gone, at once |
| Markup valid through a day already past | `expired` | It is gone, at once |
| A redirect to the site's home or search | `moved_away` | Gone when the check before found a sign too |
| No markup, and words saying it is closed | `closed_text` | Gone when the check before found a sign too |
| No markup, nothing said | `present` | Nothing |
| No answer: robots.txt, an error, a host given up on | `refused` | Nothing (invariant 3) |

A sign needs a second because a home page is also where some sites send a posting they moved, and "no longer available"
is also a footer. A copy its page ended does not come back by a listing that is no evidence: an aggregator lists closed
postings for weeks, which is why the copy is checked at all. A complete listing that shows it again still brings it
back (ADR-0005 rule 6).

**6. A followed page is archived like any page and kept for the window only** (ADR-0003 addendum of 2026-10-05). What it
said is in the content of the copy it described.

**7. Where it runs.** After the boards and after the run's status is settled — a page a link led to is not a board that
failed — and before linking, so a copy described by its page is linked by what the page says. A rebuild reads the
followed pages again from the archive, after the boards, without the network.

## Consequences

Positive:

- peviitor.ro's copies gain a description and a date where their page has markup, and so a level, a stack and a
  language; "Needs a look" and "date unknown" shrink by those.
- Copies on incomplete listings can end: by a 404, an expired posting, or two signs in a row.
- A page that states its employer's identifier, as careers.ing.com states ING's Workday requisition, gives linking an
  identifier to match (ADR-0004 addendum of 2026-10-05).
- Every host is visible as a source, with its robots.txt verdict and its health.

Negative, accepted:

- More hosts are reached than a person declared. Each is treated as a board would be, under its robots.txt, at a second
  a request, one at a time, and named in the report's coverage; one that objects can be named in the configuration.
- A page without schema.org markup gives only a check. Reading an ATS tenant's page through its provider's adapter is
  possible and left until it is worth it.
- A sign of closing can be wrong twice in a row, and a 200 page that says nothing keeps a closed copy until the window
  drops it. Both err on keeping a vacancy, as invariant 3 does.
- A run takes longer and the archive holds more: estimated two to four minutes and 60–90 MB over the window. Measured
  below, both were far less.

## Measured on the first run (run 8, 6 October 2026)

- **211 pages on 49 hosts, in 27 seconds**: hosts side by side, the busiest (hipo.ro) at 80 pages. The whole run took
  six and a half minutes, as before.
- **96 described, 77 present, 23 expired, 8 absent, 6 moved away, 2 unanswered.** 47 copies were described for the first
  time; 31 ended. The 23 expired were all one employer's SmartRecruiters postings, posted together on 14 July with one
  `validThrough` for all of them: a batch taken down, and older than the freshness window in any case.
- **611 KB for 196 bodies**, about 3 KB a page compressed: a run's pages are a few hundred kilobytes, so the window
  holds megabytes, not the 60–90 MB estimated.
- The report, against the rules of package 7 on the day before: in the Bucharest intent 49 matches (39), 149 to look at
  (177), 43 without a date (88); in the remote intent 29 matches (27), 99 to look at (90), 17 without a date (30).

## Addendum, 2026-12-21: one host's defect is that host's outcome

Run 50 ended with no report and no digest on an error met while reading one followed page. Writing a host's checks
was guarded; reading its pages was not. The boards were read by then, so everything they found waited for a later run.

**Anything a followed host throws is that host's outcome**, as a board's defect is a board's: the whole of its work is
inside one catch, its attempt is recorded `parse_error`, and the report names it with what was thrown, in the notes at
the top and beside the pages followed. Its commit is rolled back, so no check is recorded and its copies are due again
in the next run. The run's status stays the boards', and the process ends as before. A run being stopped, an `Error`,
and a failure to record the failure still end the run: the last most likely means the database is gone.

Choosing the pages, linking, retention and the index are not caught: a report without them would be wrong, not merely
incomplete. A rebuild is not caught either: it delivers nothing, and calibrating wants the trace at once.
