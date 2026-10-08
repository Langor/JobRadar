# ADR-0021. Sitemap-indexed sources: the listing is the sitemap, pages are fetched on change

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Extends the extraction table of ADR-0013; follows ADR-0005, ADR-0014, ADR-0018, ADR-0019

## Context

Radancy (TalentBrew) carries a large part of the corporate segment, including two employers with
substantial Bucharest presence. Probed on 2026-09-12:

| | `careers.ing.com` | `jobs.worldline.com` |
|---|---|---|
| robots.txt | `Disallow:/search-jobs/` — the search path is explicitly closed | allowed, except `/applybutton/` and `/talentcommunity/` |
| Search page | closed by robots | open, but contains no posting links; `/search-jobs/results` returns the whole page, not JSON |
| `sitemap.xml` | 1708 URLs, 697 of them postings, 1707 with `lastmod` and `changefreq` | 330 postings, all with `lastmod` |
| Posting page | JSON-LD `JobPosting`: `title`, `datePosted`, `employmentType`, `identifier` (`REQ-…`), `hiringOrganization`, `jobLocation` with `addressCountry: RO`, `description` ≈ 7.7 KB, `baseSalary`, `url` | no JSON-LD; labelled pairs: `Request ID`, `Posting Start Date`, `Job Area`, `Work Site`, `Contract Type`, `Brand`, `Job Location` |
| Bucharest postings | 99 | ~80 |
| Page size | 862 KB | 78 KB |

So the listing is not the search page. It is the sitemap — which is both the permitted path and the
machine-readable one, since sitemaps exist for crawlers.

The arithmetic rules out the naive approach: fetching all 697 ING postings every run is roughly 600 MB
and 697 requests against one host per day. That is not thoroughness, it is abuse.

## Decision

**A new extraction mechanism: sitemap index plus per-page extraction.** Tier 3 under ADR-0014, hence
this record.

1. **A sitemap is a complete listing.** Unlike an RSS feed, which caps at ten or twenty items, it
   enumerates everything. Absence from the sitemap therefore *is* evidence of disappearance under
   ADR-0005, and such sources produce proper `GONE` decisions.
2. **`lastmod` gates page fetches.** A posting page is fetched when it has never been fetched or when
   its `lastmod` moved. This is a conditional request at item granularity, and it is what makes an
   862 KB page affordable. The value is stored per posting.
3. **URL pre-filtering only ever excludes.** ING URLs carry the city (`/en/job/bucharest/…`) and
   Worldline puts it at the start of the slug, so postings in cities outside every active intent's
   scope are skipped without a request. Anything unparseable or ambiguous **is fetched** — the same
   rule as ADR-0018, where unknown never excludes. Otherwise remote postings and postings whose URL
   city disagrees with the text would silently vanish.
4. **A per-run cap on posting fetches, with carry-over.** The remainder is fetched in the next run,
   ordered by `lastmod` recency, so a first encounter with 697 postings spreads over several runs
   instead of hammering one host. The per-host delay and concurrency limit of ADR-0019 apply to every
   one of those requests.
5. **Page extraction depends on the template, not on the vendor.** ING is handled by the generic
   schema.org adapter with no new parsing code. Worldline is handled by **label-driven** extraction:
   locate the label text, take the adjacent value. Labels are content, and content changes less often
   than the CSS class names a redesign rewrites.
6. **The locale is pinned.** These sites serve locale variants (`?locale=de_DE`), and labels are
   localised with them. Requests pin English explicitly, or label-driven extraction breaks the day
   someone's geo-routing changes.

Parsing details found while probing, to be preserved as fixtures: ING returns `datePosted` as
`2026-9-11`, without zero padding, which a strict ISO parser rejects; and `employmentType` is the free
text `Full time` rather than the schema.org enum `FULL_TIME`, so the attribute precedence of ADR-0018
must tolerate both spellings.

## Consequences

Positive:

- Two employers add roughly 180 Bucharest postings, more than the entire manual survey contained. Most
  will be filtered out by the market gate, which is what a funnel is for.
- One adapter covers the whole Radancy segment, and the ING half needs no adapter at all.
- Change detection is cheaper and more precise than conditional requests on a listing: `lastmod` is
  per posting.
- Disappearance decisions are sound here, because the index is complete.
- The whole path is robots-compliant, including on a site that explicitly closes its search.

Negative, accepted:

- Two template variants to maintain, and the labelled-pairs variant is the most fragile extraction in
  the system after SmartRecruiters. It must fail loudly per ADR-0013.
- Pre-filtering is deliberately over-inclusive, so some pages are fetched and then discarded.
- The first run against a new sitemap-indexed source is spread across several runs by the cap, so
  coverage of a newly added employer ramps up over days rather than appearing at once.
- Sitemaps are generated on a schedule (`changefreq: weekly` at ING), so a posting can exist before it
  is listed. This source is therefore slower to see brand-new postings than a push-style ATS feed —
  worth stating in the report rather than pretending latency is uniform across sources.

## Addendum, 2026-09-30: a sitemap's completeness is established per source

Point 1 holds for the sitemaps it was written from, but not for every sitemap. A Workday tenant's sitemap lists
exactly a hundred postings, without `lastmod`, against 672 open; a large job board's sitemap holds a fraction of
its postings. Completeness is therefore corroborated per source and declared on the board, never assumed from the
kind (ADR-0013 addendum of the same date).

Found with it, for the adapter and its fixtures: the SuccessFactors Recruiting Marketing family — Worldline,
Vodafone, NTT DATA, BCR — uses the pre-2006 namespace `http://www.google.com/schemas/sitemap/0.9`, which a parser
of `sitemaps.org` alone reads as empty; some sitemaps are gzip-compressed; and one board publishes a sitemap of
expired listings, a positive disappearance signal worth modelling if it is connected. Worldline is of that family,
not Radancy. Its label-driven variant is named `labelled-pairs` in the adapters' catalogue, after the template
rather than any vendor.

## Addendum, 2026-10-01: what building the adapter settled

**Posting pages are found by their path**, a segment such as `job`, `jobs` or `job-offers` followed by more; pages of
a sitemap that are not postings are not listed. A page that carries no posting — expired, or redirected to the search
— is listed and not described; one unreadable page is one posting not described, and the board fails only when none
of three or more pages reads, which is the template changing.

**The pre-filter of point 3 is learned, not listed.** Where a site puts the place in a posting's address, the pages
already read say in their markup which country each place is in. A page is not fetched when its place was seen at
least twice, and always outside the board's scope. A place seen once, or ever inside the scope, and an address without
a place are fetched as always (invariant 5). It needs a scope that names countries: the boards of ING and Allianz are
scoped to Romania, their hubs, although their sitemaps list the group worldwide. Allianz publishes no Romanian sitemap
and no place in its addresses, so for it the cap of point 4 alone spreads the first pass; with the archive compressed,
that costs time, not space.

**SuccessFactors pages** keep a posting's places as several addresses of one place, each written whole into the street
address, and some keep the title and description outside the posting's scope; both are read. Their dates are written
as Java's `Date.toString`.

## Addendum, 2026-10-02: what the pages actually said

**Phenom's page state.** Adobe's newest pages came with the JobPosting markup left empty, failing the board; the
posting is in the page's own state, `phApp.ddo`, which its scripts render from, and a Phenom page without markup is
read from there. The state also tracks every date a posting was posted on, while the markup's date moves with each
repost — a posting first posted in February showed September — so a Phenom posting is dated by the first date the
state tracks (ADR-0016 point 4).

**Text encoded twice.** One board of many employers writes its JSON-LD as UTF-8 that was once read as Latin-1, so
"telecomunicații" arrived as "telecomunicaÈii" and no word in it matched; RemoteOK's feed does the same to its fields.
Such text is repaired when all of it reads back as UTF-8, and left alone otherwise.

**A page's own label beats its markup.** The same board marks every hybrid posting TELECOMMUTE and states "Remote
work: Hybrid" in its table; a "Remote work" label on a posting page now gives the arrangement.

**SuccessFactors addresses** — "Pune, IN" in the street address and nothing else — give the country by the code after
the city, in that one shape; elsewhere two letters after a comma are still too often a state.

## Addendum, 2026-10-08: a page that does not read is counted, not only skipped

A posting page that describes no posting leaves its posting listed and undescribed, and the board fails only when no
page read in the attempt describes one (addendum of 2026-10-01). On one board 45 of 385 pages failed that way for
weeks — the microdata stated the title twice and read as none — and nothing showed it until a run read only those
pages and the board failed with "the template has changed", which it had not.

So the listing now carries the pages it read that described no posting, each with its reason: the parse error's
message with the page's address taken out, so that pages failing alike share one reason, or "the page carries no
posting" for a page without the markup, such as a redirect to the search. A run logs a warning per board with the
count and the commonest reasons, the board's outcome in the report's Coverage says the same, a "Pages unread" column
gives the count, and the report's notes say how many boards read only part of their pages. A board whose pages all
fail names the first page and its reason in its error, in place of "the template has changed". A board still fails
only when no page reads: the count makes a partial failure visible, it does not turn one into a failed board.
