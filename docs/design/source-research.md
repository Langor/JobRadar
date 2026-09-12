# Source research log — September 2026

Everything here was established by probing, not by assumption. It is the seed data for the source
registry of ADR-0014: rows marked *connectable* become `active` sources, rows marked *candidate* become
`candidate` sources carrying their verdict, and the stale entries are corrections to the target list.

Method: for each target employer, fetch the careers page and look for an ATS vendor signature; for each
candidate source, check `robots.txt` first, then look for a machine-readable listing (feed, sitemap,
JSON endpoint) and for structured markup on a posting page.

## Connectable

| Source | Mechanism | Evidence | Notes |
|---|---|---|---|
| Greenhouse, Lever, Ashby, Workable, Recruitee, Teamtailor, Personio | structured ATS feed | inherited from the prototype, verified on live boards | SmartRecruiters is the eighth provider but is HTML-only — see below |
| **UiPath** | Ashby, slug `uipath` | `api.ashbyhq.com/posting-api/job-board/uipath` → HTTP 200, JSON, 47 postings in the first 425 KB of ≈1.5 MB, 21 Romanian city mentions | Resolved by discovery; the target list had `null`. Large Romanian product employer |
| **ING** | sitemap index + JSON-LD on the posting page | `sitemap.xml`: 1708 URLs, 697 postings, 1707 with `lastmod`; posting page carries `JobPosting` with `title`, `datePosted`, `employmentType`, `identifier`, `hiringOrganization`, `jobLocation` (`addressCountry: RO`), `description` ≈ 7.7 KB. **99 Bucharest postings** | `robots.txt` disallows `/search-jobs/`; the sitemap path is permitted. ADR-0021 |
| **Worldline** | sitemap index + labelled pairs on the page | `sitemap.xml`: 330 postings, all with `lastmod`; page exposes `Request ID`, `Posting Start Date`, `Job Area`, `Work Site`, `Contract Type`, `Brand`, `Job Location`. **≈80 Bucharest postings** | ADR-0021 |
| **Luxoft** | embedded JSON in the listing + JSON-LD on the posting page | `/jobs?country[]=Romania` is server-rendered and embeds a JSON array (title, subtitle, city, location, url) for 30 postings; posting page carries `JobPosting` with `datePosted`, `employmentType` | robots permits everything except four utility paths. Eight of twenty-six vacancies in the manual survey |
| **Betfair Romania** | schema.org **microdata** on the posting page | `JobPosting` and `datePosted` present as microdata, not JSON-LD | The reason the generic adapter must read both representations |
| **Tremend** | WordPress RSS `/career/feed/` | 10 items with `content:encoded` and `pubDate` | **Structurally incomplete** — ten items only |
| **RemoteOK** | public JSON API | `remoteok.com/api` → HTTP 200, JSON, 636 KB | Remote-only scope. Payload states a mandatory condition: a followed link back |
| **WeWorkRemotely** | RSS per category | `application/rss+xml`, 55 KB | Remote-only scope |
| **SmartRecruiters** | CSS selectors | `careers.smartrecruiters.com` serves no robots.txt (404), so it is unrestricted; but there is no JSON: the board is HTML, `/{company}/api/more?page=N` returns HTML fragments, and posting pages carry no JSON-LD | Six of the eight ATS-reachable vacancies in the manual survey. `api.smartrecruiters.com` disallows everyone except LinkedInBot |

## Candidates, with verdicts

| Candidate | Verdict | What it needs |
|---|---|---|
| **Workday** | Mechanism known, no target employer found on it yet | `POST /wday/cxs/{tenant}/{site}/jobs` with a JSON body; `limit` above 20 silently returns zero postings with HTTP 200. Contract fixed in ADR-0022; an adapter is tier 2 work when a target appears |
| **Taleo** | Same shape as Workday — POST with a JSON body | A tenant among target employers, then an adapter |
| **SuccessFactors** — Vodafone, NTT DATA Romania | Vendor confirmed (`performancemanager5.successfactors.eu`) | Public career sites are JavaScript-driven and the data API is authenticated; needs its own investigation before any decision |
| **Phenom People** — Allianz | Vendor confirmed | Unknown listing mechanism |
| **Avature** — Siemens | Vendor confirmed | Unknown listing mechanism |
| **Endava** | Not connectable as it stands | HubSpot-hosted, listing rendered client-side, no sitemap (`/sitemap.xml` answers 200 with HTML), no `JobPosting` on the listing page. Would need its XHR endpoint. Manual URL entry covers it meanwhile |
| **Accesa** | Not connectable as it stands | `sitemap_index.xml` is a urlset of 243 URLs with 18 job-like entries, but the sampled entry answers 404 — the sitemap is stale. `robots.txt` explicitly disallows `/api/` and `/_next/`, i.e. exactly the machine-readable paths |
| **undelucram.ro** | Deferred, layer 2 | A dedicated job sitemap exists (`/sitemaps/jobs-sitemap-en-1.xml`, 1606 URLs, no `lastmod`) but the entries are listing pages (`/en/jobs?page=N`), and pages carry no `JobPosting` markup |
| **bestjobs.eu** | Deferred, layer 2 | robots permits everything; no sitemap at `/sitemap.xml` or `/sitemap_index.xml`; listing mechanism unknown |
| **peviitor.ro** | Deferred, layer 2 | `/v6/?q=` answers 403 and `/v7/search/` answers 404; the project is open source, so the correct call belongs in their repository rather than in guesswork |
| **ejobs.ro** | Deferred, layer 2 | robots has narrow `Allow` rules for pagination paths only; what is permitted needs reading carefully before anything is fetched |
| **EURES** | Deferred | The old REST path answers 404; the current API needs locating |
| **BambooHR, Breezy, Pinpoint, Rippling** | Endpoint shapes known from vendor documentation | No target employer is known to be on them; verify against a live tenant when one appears, with a robots check per host |

## Corrections to the target list

| Entry | Problem |
|---|---|
| LSEG — `careers.lseg.com` | The host does not resolve |
| Playtech — `playtech.com/careers` | Answers 404; the path has moved |
| Paysafe, eMAG, FintechOS, Bitdefender, Deutsche Bank | Careers pages carry no vendor signature — client-rendered or a vendor outside the detection list. Each needs its own look |

## What the research changed in the design

1. **A sitemap is a listing** — a complete one, unlike RSS. It produces valid disappearance decisions and
   `lastmod` gives change detection per posting (ADR-0021).
2. **The fetch contract had to become a request descriptor** because Workday and Taleo serve their boards
   by POST with a body (ADR-0022).
3. **schema.org arrives as microdata as well as JSON-LD**, so the generic adapter reads both (ADR-0013).
4. **Structural incompleteness is a property of a class of sources**, not a Teamtailor quirk: RSS feeds cap
   at ten or twenty items, and Workday silently caps at twenty per page.
5. **Terms of use belong on the source row.** RemoteOK requires a followed backlink; that is an interface
   obligation (ADR-0013, ADR-0014).
