# ADR-0024. Coverage first: boards of many employers are sources, the employer is an attribute

- Status: accepted
- Date: 2026-09-30
- Decision made: deliberately, by the owner, overturning the layer-2 deferral of ADR-0013
- Follows: ADR-0004, ADR-0005, ADR-0013, ADR-0014, ADR-0017

## Context

ADR-0013 ranked sources by extraction leverage and deferred aggregators and local job boards to a
"layer 2" — after the connected company sources stop being the bottleneck. The data model followed: a board
belongs to exactly one company (`radar.board.company_id NOT NULL`), and a vacancy's employer is the board's.

The second source sweep (docs/design/source-research.md) measured the boards. On hipo.ro, 28 of 36 Java
postings duplicated company sources already connected; peviitor.ro republishes other boards; RemoteOK and
WeWorkRemotely held almost nothing relevant. By that evidence alone the deferral would stand.

The owner weighed it differently. The tool exists to catch vacancies for one job search: where a vacancy was
seen does not matter, catching it and noticing it in time does. A board that adds even a few postings no
company source carries — a remote employer absent from the list, a small Romanian firm with no ATS — is worth
its cost, and duplicates in a selection are an annoyance, not an error. Company information is useful but
optional; the vacancy is what matters.

## Decision

**Boards of many employers are first-class sources.** Job boards, remote boards and aggregators are imported,
registered and polled like company boards, under the same access policy: robots.txt, honest identification,
their terms of use, no headless browser, never LinkedIn (ADR-0013 §6–§8 unchanged).

1. **A board may have no company.** `radar.board.company_id` becomes optional. Such a board's employer is an
   attribute of each vacancy it lists, taken from the posting when the posting names one, and absent otherwise.
2. **The employer of a vacancy is optional information.** Nothing downstream may require it: scoring, the
   delta and notifications work on the vacancy. Company attributes — sector, the bank-screening flag — are
   shown when known.
3. **Duplicates are tolerated now and tracked later.** The same position on an employer's ATS and on a board is
   two postings until cross-source linking (ADR-0004) joins them. Linking is no longer "with layer 2 sources,
   some day"; it is the next step once such boards produce postings.
4. **Absence on a board of many employers is evidence only of its own listing.** A posting gone from a board is
   gone from that board; the scope and completeness rules of ADR-0005 and ADR-0014 apply per source as before.
   A board that republishes others declares itself incomplete unless its listing is shown to be whole.
5. **Dates keep their provenance.** A board's publication date is often a re-indexing date, which was the
   prototype's original argument for ATS feeds; `published_at_provenance` records where a date came from, and a
   company source's date wins when two postings are linked.

The market metrics of ADR-0017 are unaffected in their definitions: the vacancy metric counts vacancies, and the
company metric counts vacancies whose employer is known, which the report states.

## Consequences

Positive:

- Coverage rises where company sources are thin: remote roles open to Romania (Himalayas held 155 Java postings
  open to applicants in Romania) and small employers without a machine-readable listing.
- Adding a board is the same data-only operation as adding a company board when its kind is known (ADR-0014).

Negative, accepted:

- More duplicates until cross-source linking exists; the report and notifications will show some positions twice.
- Employer names from boards are raw strings — a legal entity on one board, a brand on another — and matching them
  to companies is entity resolution the system does not do yet.
- The snapshot archive grows faster, which brings the retention question of ADR-0003 closer.
- Some boards forbid automated access to their site while offering an API (Himalayas); only the documented
  channel is used, and its obligations go into the source's terms of use.

## Addendum, 2026-10-01: the employer a posting names

`radar.posting_content.employer_name` keeps the employer a posting names, as it names it, for every board that states
one; the report shows the board's company when there is one and this name otherwise. Matching names to companies is
still not done. The first boards of many employers are connected: Himalayas through its documented API, peviitor.ro
through the search API its own site calls, hipo.ro through its sitemap, RemoteOK and We Work Remotely through their
feeds. The ones that republish others, and the feeds of the latest postings, are declared incomplete and are never
evidence of absence (point 4); Himalayas' search is whole for its query and counts as a listing.

## Addendum, 2026-10-05: duplicates are linked

Point 3 is built: one position on an employer's board and on boards of many employers is one vacancy group, shown once,
through the employer's own posting, with the other sources named (ADR-0004 addendum of 2026-10-05), and point 5 with it:
the employer's date wins. The employer a board of many employers names is matched to a company by the names the owner
lists for it (`also-known-as`), never by a part of a name.

Two things the first linking showed about these boards. Their employer names can be wrong, not only differently
written: peviitor.ro names four Deutsche Bank postings, whose addresses are Deutsche Bank's, "DEUTSCHE BAHN CARGO" — an
address outweighs a name. And their work arrangement is often a default: their "on-site" was hybrid or remote at the
employer in 35 of 36 linked copies, so it fills no unknown of a group. A posting no employer board carries still reads
it as stated, which can place a remote vacancy as an office one (docs/design/deferred.md).

## Addendum, 2026-10-19: Himalayas closes its paging to robots

Run 18 found Himalayas blocked: the fetcher refused `…/jobs/api/search?q=java&country=Romania&page=1`. Its
robots.txt (read by hand on 19 October) now has, for every user agent, `Disallow: /jobs*&page=` and
`Disallow: /jobs/*?page=` — every address under `/jobs` that carries `page=`. The API itself is not closed: the search
without `page=` and the browse feed with `cursor=` are allowed. The search pages only by `page=`; the API page says so.

Decided:

- **Only the first page of the search is read, sorted by `recent`** (`HimalayasAdapter`), unless the board's address
  states another order. It holds twenty postings; on 19 October they spanned the last four days of Java postings open
  to Romania, of 253 the search counts. Runs a day apart see what was published between them, which is what the remote
  intent asks of this board.
- **That listing is a part of the board by the source's rule, `partial_structural`, not truncated**: nothing failed,
  and the rest may not be asked for. `PagedJsonAdapter.pagesReadable` says how many pages a source allows; a listing
  that read all of them short of its total is structurally partial. Its absences prove nothing (invariant 3), as they
  proved nothing before, when most reads were truncated anyway.
- **Attempts archived before 19 October are still read back**: they asked for page 1 as `page=1`, and
  `PagedJsonAdapter.archivedPages` lets an adapter name the addresses a page was asked under before (invariant 2).

Rejected:

- **Walking the browse feed with `cursor=`**, which robots.txt allows and the API page names as the way to collect
  every job for a country: the feed holds 128,782 jobs, twenty to a request, about 6,400 requests a run to keep some
  hundreds. That is no use of a shared public allowance, and the archive would grow by the whole feed.
- **Asking for later pages any other way**: whatever the parameter is called, robots.txt says what may be asked, and a
  path around it is a bypass (invariant 13).
- **An API key**: it raises the rate limit, not what robots.txt allows, and creating one is the owner's account.
