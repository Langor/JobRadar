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

## Addendum, 2026-10-13: what the unread pages of two boards were

The count of 2026-10-08 showed two boards read in part in run 14, and each was a different thing.

### Addresses that are not posting pages

Société Générale's 46 unread pages of 69 were the same 46 in every run since the board was added: the pages that
describe its professions, `/en/jobs/<family>/<profession>`, beside postings under `/en/job-offers/`. Both fit the
pattern of a posting page, none ever described a posting, and since an undescribed page is asked for again in the next
run, each run fetched about 32 MB of them.

- **A sitemap board may declare `excluded-paths`** in the company list: path prefixes under which an address is no
  posting page. Such an address is neither read nor listed nor counted as unread. `radar.board.excluded_paths` (V13)
  holds them, and a named CHECK allows them to a sitemap only.
- **It can only exclude** (invariant 5). The file refuses a path that is not the start of one — a bare `/` would exclude
  the site, and a prefix without the slash could match inside a segment.
- **It is declared, not learned.** A rule that stopped asking for pages that never read would have hidden the board
  whose title came twice (addendum of 2026-10-08) just as well: its 45 pages never read either, and the fault was the
  reader's. Which paths of a site hold no postings is the owner's statement, with the evidence in the file.

### A posting published in another language

Worldline's 21 unread pages of 145 were postings published in German or French. The reader asks for every page in
English (§6), and for a posting published in another language the site redirects to that language's page whatever was
asked. Its labels are then that language's, and matched none the reader knew.

- **The labelled-pairs reader holds the labels of each language a posting was seen in** — English, German, French, as
  101 archived pages state them — and tells the language by the label of the request's number, not by the page's
  declared language: labels are the content the reader already rests on (§5).
- **A date is read in the order of that language.** `02.09.26` and `17/09/2026` are day first, `9/4/26` month first, and
  nothing in the digits says which.
- **A page with the labels of no language known here still describes no posting** and is counted as unread, so a new
  language shows in the report rather than passing silently (invariant 11).

Accepted for now: a requisition published in two languages is two addresses in the sitemap and so two postings of one
board. The one in another language fails the language gate of the intents; for market slices it is a duplicate, and
`docs/design/deferred.md` keeps it.

### The pages by name

A count per run does not say whether a page failed once or has never read: a posting is not recorded until its page
describes it, so a posting whose page has failed in every run since it was listed was named nowhere.

- **A board's outcome carries its unread pages by address,** each with its reason, and the report lists them folded
  under Coverage, up to twenty for a board.
- **Beside each stands the number of the board's latest reads in a row that asked for the page.** It is read from the
  archive, not kept in a table: a page that describes its posting is asked for again only when its `lastmod` moves, so
  a page asked for run after run has read in none of them. The pages asked for longest come first.

- **A page that answered with nothing to read is named with them.** Until now only a page with a body could be
  unread; one the host answered 400 to was merely not read, in every run, and its posting never described. It is named
  with the status it answered. A 404 or a 410 is left out: that is an answer, that the posting is gone. Such pages
  never fail a board, which still fails only when no page that answered describes a posting: a few postings closed
  between the sitemap and the read are no template that changed.

A table of unread pages waits until the counts stay above zero for reasons these decisions do not cover.

## Addendum, 2026-11-16: a posting's text that is not in its description

A posting is interpreted from its description, and the markup reader took it from the `description` of the
`JobPosting` alone. One board of many employers, hipo.ro, writes the employer's introduction there and the job
itself under `responsibilities`, `qualifications` and `skills`. Nothing failed: every page described a posting. But
of 1,144 pages of its active postings in the archive on 16 November, 1,077 held more text outside the description
than in it, the median 784 characters against 4,000, and a full-stack role whose page lists its whole stack was
interpreted from two sentences about the employer. In run 35 the board gave 26 of the 50 vacancies that asked for a
look in Bucharest, most of them for a stack "nothing in the posting says".

Decided:

- **The text properties beside the description are read after it:** `responsibilities`, `qualifications`, `skills`.
  A value the text already holds is left out, and a part a later value holds whole gives way to it, so text a site
  repeats under several properties is read once. Values are compared by their letters and digits, since the same
  sentences come with other markup. `experienceRequirements` and `educationRequirements` are not read: on the two
  sites of the archive that fill them they repeat one of the others behind a label of the site's own, and such a
  label, "1 - 5 ani experienta", would be read as the level of every posting.
- **A page that holds its text whole is read from there.** That board's markup carries the text with its tags taken
  out and nothing in their place, so "UI frameworks" and "Node.js" of two list items arrive as "frameworksNode.js"
  and neither is a word (invariant 12). The page holds the same text as written in one element, `#anunt-content`,
  which stands in the markup's place when it is there and not empty. Without it the properties are read, run
  together as they are: less than the page says, more than the introduction.
- **Measured before it was written,** on the thirty latest pages of every source in the archive: beside that board
  and its pages that copies link to, only one employer's pages gain anything, a list of skills of about a hundred
  characters. Another site states `responsibilities` and `skills` that its description already holds, and one ATS
  marks both up inside the description element; neither changes.

The text of a posting read before is replaced when its page is parsed again, which a rebuild does for the pages the
archive still holds: thirty days of them. A posting older than that keeps the introduction, and is outside every
intent's freshness and every slice's period by then. The descriptions grow by about 4 MB for the postings active
today and about 3 KB for each new one.

### What the rebuild showed

Rebuilt from the archive on 16 November and compared with the layer of run 35, posting by posting:

- **1,016 postings of the board were read again,** the median text 738 characters before and 4,092 after. Fifteen
  texts are shorter than the introduction they replace, two of them one line: pages that state nothing more.
- **The language follows the text.** 103 postings read as Romanian from the employer's introduction are English by
  their text, and 147 that stated no language are English. 33 read as English from an English introduction lost
  that reading; the thirty looked at are Romanian or German texts, or one of the two stubs. That was the error that
  matters, in both directions, and nothing had shown it.
- **A level and an arrangement are read from the text too:** 328 postings gained a level from the years of
  experience their text asks for, and 181 are hybrid by their description where the board's field states its
  default.
- **In the report:** two software roles went from a score of 4, asking for a look, to 32 and 31 among the matches
  for Bucharest; a third, excluded as requiring Romanian, is a match. Of the pages copies link to, one employer's
  list of skills names a second language beside Java, and that copy's stack is now unknown: it asks for a look
  where it was a match with a score of 5.

The rebuild also wrote 29 versions on four other boards. They are not this change: a rebuild replays the thirty
days of the archive in order, and a page that changed within them yields its earlier text again as a version with
an earlier date. The latest version of a posting is the one observed last, not the one written last.
