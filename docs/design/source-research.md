# Source research log — September 2026

Everything here was established by probing, not by assumption. It is the seed data for the source
registry of ADR-0014: rows under *Connectable* become `active` sources, rows under *Candidates* become
`candidate` sources carrying their verdict, and *Corrections* fix the target list.

Two sweeps are recorded. The first (2026-09-12) probed the prototype's target list and a first set of
candidate sources. The second (2026-09-29/30) re-checked every source of the first, resolved the
target employers the first left unresolved, searched for new employers and surveyed job boards. Where
the two disagree, the second wins and the change is listed under *What changed since 12 September*.

## Method

For each employer or board, in this order:

1. **robots.txt first**, evaluated per RFC 9309 for the product token `JobRadar` and for `*`, on every
   host a request reaches — redirect hops included. A 4xx robots.txt means unrestricted, an unreachable
   or 5xx one means fully disallowed.
2. **A vendor signature** on the careers page: an ATS host, a vendor CDN, a vendor's page state.
3. **A machine-readable listing**: a feed, a sitemap, a JSON endpoint the page itself calls, embedded
   page state — and schema.org `JobPosting` (JSON-LD or microdata) on a posting page.

A provider and tenant are recorded only when the employer's own page or a public board naming the
employer points at them. Web search found candidates; a search hit on a board named after the company
counts as evidence, a tenant name tried by hand never does (invariant 13).

Requests identified themselves as `JobRadar/0.1 (personal job-search agent; source research)` and
waited at least 3 s between requests to one host. Walking a sitemap index sent up to eleven requests in
a row to one host in the first half of the sweep; after that, five in a row were followed by a 20 s
pause. No accounts, no forms, no headless browser, no LinkedIn. 646 requests to 162 hosts; the most to
one host was 48, walking ejobs.ro's 68 listing sitemaps.

**How relevance is counted.** *RO* is the number of postings whose own location field says Romania,
taken on the probe date. *JVM* is the number of those whose **title** contains Java, Kotlin, Spring or
JVM as a whole word; *JVM (text)* widens that to the description, which also catches Android and QA
roles. The counts are a snapshot for ranking parsers (ADR-0013 §2), not a market measurement.

## Priority: expected relevant vacancies per parser

| # | Parser | Tier | Sources it opens | RO | JVM | Notes |
|---|---|---|---|---|---|---|
| 1 | **Sitemap + schema.org** (ADR-0021, generic adapter, JSON-LD and microdata) | 1 | ING, Société Générale, Vodafone, NTT DATA, BCR, Allianz, Adobe, Hootsuite, METRO.digital, Glovo; Axway with a URL variant | ≈ 440 + SocGen | ≥ 23 | Highest leverage in the survey. SocGen, Allianz and Adobe have no city in the URL, so no pre-filter: the per-run cap carries the first pass |
| 2 | **SmartRecruiters**: JSON listing, HTML posting page | 1 | Endava, Inetum, Coface, Deloitte Romania, Playtech | 147 | 25 | The listing is JSON now, not CSS selectors — see *What changed* |
| 3 | **Workable** | 1 | Mindera, Garmin Cluj, Logifuture, FlowX.AI | 83 | 4 + 30 (text) | Mindera posts one role once per city, so its 30 are far fewer vacancies after grouping (ADR-0004) |
| 4 | **Workday** (ADR-0022 POST listing, JSON-LD pages) | 2 | LSEG, Worldpay, CrowdStrike, Accenture, SS&C, MassMutual Romania | 170 | ≥ 9 | First target employers now exist; the tier-2 condition of ADR-0022 is met |
| 5 | Lever / Ashby / Greenhouse | 1 | Qualysoft, Brillio · UiPath, Alchemy, Siena · Bitdefender, Onapsis, Amdaris, Cresta, Bitpanda, Kambi | 30 · 24 · 48 | 7 · 8 · 5 (text) | |
| 6 | Worldline labelled pairs (ADR-0021 template variant) | 2 | Worldline | 73 | 7 | |
| 7 | Deutsche Bank job API (vendor BeeSite) | 2 | Deutsche Bank | 107 | 6 | One employer, one parser, justified by volume |
| 8 | Amazon job search JSON | 2 | Amazon | 21 | 7 SDE titles; 11 with Java in the qualifications | |
| 9 | Capgemini job API | 2 | Capgemini | 89 | 4 | |
| 10 | Luxoft embedded page state | 2 | Luxoft | 60 | not re-measured | Format changed — see *What changed* |
| — | Oracle Recruiting Cloud, Avature, Teamtailor and Personio tenants found, RemoteOK, WeWorkRemotely | 1–2 | see below | | ≈ 0 now | Low yield at the moment; keep as sources or candidates, not first work |

## Connectable

Tier as in ADR-0014: 1 means a source of a known kind (data only), 2 means a new adapter. Every row
passed robots.txt for the listing and for posting pages.

### Structured ATS feeds

| Employer | Provider · tenant | Pointer | Postings · RO · JVM | Notes |
|---|---|---|---|---|
| UiPath | Ashby · `uipath` | uipath.com/careers links jobs.ashbyhq.com/uipath | 104 · 18 · 6 (text) | Full payload 1.45 MB |
| Bitdefender | Greenhouse · `scbitdefendersrl` | bitdefender.com careers script fetches `boards-api.greenhouse.io/v1/boards/scbitdefendersrl/offices` | 56 · 34 · 3 (text) | New in this sweep |
| Alchemy | Ashby · `alchemy` | careers page links the board | 19 · 3 · 2 (text) | From the prototype |
| Amdaris | Greenhouse · `amdaris` | prototype only: the careers page now redirects to an image | 9 · 2 · 1 (text) | Pointer no longer visible on the company site. **404 since run 18 (19 October 2026)** on `boards-api.greenhouse.io` and on `job-boards(.eu).greenhouse.io`; amdaris.com/jobs, rendered by a Greenhouse plugin, lists no postings and links no other board. Kept active, since a board can be unpublished for a while; closed if it still answers 404 after a week of runs |
| Signicat | Teamtailor · `signicat` | prototype; `/careers` now 404 | 10 · 1 · 0 | Top-of-board feed, structurally incomplete |
| FlowX.AI | Workable · `flowxai` | flowx.ai links apply.workable.com/flowxai | 22 · 4 · 0 | |
| Mindera | Workable · `minderacraft` | public board | 90 · 46 · 30 (text) | One posting per city for the same role |
| Garmin Cluj | Workable · `garmin-cluj` | public board | 26 · 26 · 4 | All Cluj; Android roles besides |
| Logifuture | Workable · `logifuture` | public board | 9 · 7 · 0 | |
| Qualysoft | Lever · `qualysoft` | public board | 110 · 25 · 6 (text) | Kotlin and Java roles in Bucharest |
| Brillio | Lever · `brillio-2` | public board | 231 · 5 · 1 | |
| Onapsis | Greenhouse · `onapsis` | public board | 7 · 4 · 1 | New Bucharest development centre |
| Cresta, Bitpanda, Kambi | Greenhouse · `cresta`, `bitpanda`, `kambi` | public boards | 91 · 5 · 0; 24 · 2 · 0; 10 · 1 · 0 | Bitpanda's board lives on the EU host, and the US API host serves it |
| Siena AI | Ashby · `siena` | public board | 15 · 3 · 0 | |
| EveryMatrix | Teamtailor · `everymatrix` | public board | 31 · 18 · 0 | Top-of-board feed |
| BearingPoint Romania | Teamtailor · `bearingpointromania` | public board | 30 · 30 · 0 | .NET and Salesforce |
| Matrix42 | Personio · `matrix42` | public board | 22 · 4 · 0 | |

### SmartRecruiters

The listing is `GET https://jobs.smartrecruiters.com/sr-jobs/search?limit=100&company={id}&keyword=`,
the JSON endpoint of SmartRecruiters' own job-search application. robots.txt on that host answers 404,
so it is unrestricted. `api.smartrecruiters.com` still disallows everyone but LinkedInBot, so posting
details come from the HTML page `jobs.smartrecruiters.com/{id}/{posting}`.

Two properties matter for the adapter:

- **The listing is capped at 100 per query.** `offset` is accepted and ignored: the second page repeats
  the first.
- **`keyword=Romania` narrows to Romanian postings**, because the keyword also matches location. The
  listing is therefore complete only for that query and only while `totalFound` ≤ 100. Anything else is
  a parse error.

| Employer | Company id | Pointer | RO (`keyword=Romania`) · JVM |
|---|---|---|---|
| Endava | `Endava` | endava.com/careers/jobs embeds `"jobBaseUrl":"https://jobs.smartrecruiters.com/Endava"` | 96 (Bucharest 27, Cluj 19, Timișoara 15, Iași 14, Brașov 7) · 20 |
| Inetum | `Inetum2` | public board | 31 · 3 |
| Coface | `Coface` | public board | 10 · 1 |
| Deloitte Romania | `DeloitteRomania` | public board | 6 · 1 |
| Playtech | `Playtech` | playtechpeople.com/jobs-our/ lists the postings | 4 (live-casino studio roles) · 0 |

Gameloft, Bosch and Glovo also sit on SmartRecruiters, but their `careers.smartrecruiters.com` boards
redirect to the companies' own fronts; Glovo is covered under the sitemap sources below.

### Sitemap-indexed sources (ADR-0021)

| Employer | Host | Sitemap | Posting page | Postings · RO · JVM |
|---|---|---|---|---|
| ING Hubs Romania | careers.ing.com | `sitemap.xml`, all `lastmod`; robots `Disallow:/search-jobs/` | JSON-LD; `datePosted` `2026-9-29` without zero padding, `employmentType` `Full time` | 734 · 103 · 18 |
| Société Générale GSC | careers.societegenerale.com | `sitemap.xml`, 650 `/en/job-offers/` URLs with `lastmod`, no city in the URL | JSON-LD, 700 KB; `datePosted` `2026/06/18` with slashes; `validThrough` earlier than `datePosted`; `employmentType` `Permanent contract` | 650 · not countable from URLs · Java roles in Bucharest confirmed |
| Vodafone (VOIS) | opportunities.vodafone.com | SuccessFactors Recruiting Marketing sitemap, legacy namespace (see below), all `lastmod` | `JobPosting` as microdata | 1382 · 76 · 1 |
| NTT DATA Romania | careers.nttdata.ro | same family; two sub-sites (`nttdataromania`, `bmwtechworks`) | microdata | 89 · 82 · 3 |
| BCR | erstegroup-careers.com | same family (Erste Group); linked from bcr.ro/ro/cariere | microdata | 389 · 40 (BCR) · 0 |
| Allianz | careers.allianz.com (Phenom) | robots declares 18 per-country indexes; `global/en` has 1749 job URLs, all `lastmod` | JSON-LD, 530 KB, no city in URL | 1749 · 77 (search facet) · not measured |
| Adobe | careers.adobe.com (Phenom) | `us/en/sitemap_index.xml`, 551 job URLs, all `lastmod` | JSON-LD, 240 KB | 549 · 18 (facet) · not measured |
| Hootsuite | careers.hootsuite.com | `sitemap.xml`, 10 job URLs, all `lastmod`; AWS WAF script on the site | JSON-LD | 10 · 1 · 0 (one Bucharest backend role mentions Java) |
| METRO.digital | careers.metro.digital | 23 job URLs with `lastmod` | JSON-LD | 23 · 14 · 0 (Scala backend) |
| Glovo | careers.glovoapp.com (WordPress over SmartRecruiters) | `sitemap_index.xml`, 268 `/job/` URLs with `lastmod` | JSON-LD | 268 · 30 · 0 (commercial roles) |
| Axway | careers-axway.icims.com (iCIMS) | `sitemap.xml`, 54 job URLs with `lastmod`, no city in URL | JSON-LD only on the `?in_iframe=1` variant of the posting URL | 54 · not measured · — |
| Worldline | jobs.worldline.com (SuccessFactors Recruiting Marketing) | legacy-namespace sitemap, all `lastmod` | labelled pairs, no schema.org; `Posting Start Date` as `7/22/26` | 308 · 73 · 7 |

The sitemaps of the SuccessFactors Recruiting Marketing family — Worldline, Vodafone, NTT DATA, BCR —
use the pre-2006 namespace `http://www.google.com/schemas/sitemap/0.9`, not `sitemaps.org`. A parser
that knows only the current namespace reads them as empty. That needs a fixture.

What run 14 showed of three of these boards (13 October 2026; the decisions are in the ADR-0021 and ADR-0022
addenda of that date):

- **Société Générale lists its profession pages beside its postings.** 46 addresses under
  `/en/jobs/<family>/<profession>` — `/en/jobs/legal/tax-expert` — describe a profession, carry JSON-LD that is no
  `JobPosting`, and never became a posting in any run; postings are under `/en/job-offers/`. The board declares
  `excluded-paths: [/en/jobs/]`.
- **Worldline answers in the language a posting was published in.** The sitemap lists `/job/<slug>/<number>/`; the
  site redirects to `/job/<slug>/<requisition>-<locale>/`, and for a posting published in German or French the
  locale is `de_DE` or `fr_FR` and the page is in that language whatever `?locale=en_US` asked. Labels seen on 101
  archived pages: `Request ID` / `Anfrage ID` / `Identifiant de la demande`, `Posting Start Date` /
  `Startdatum der Ausschreibung` / `Date de début de publication`, `Job Area` / `Job-Bereich` / `Domaine d’emploi`,
  `Work Site` / `Arbeitsort` / `Site de travail`, `Contract Type` / `Vertragsart` / `Type de contrat`, `Brand` /
  `Marke` / `Marque`, `Job Location` / `Stellenstandort` / `Site de l’emploi`. Dates: `9/4/26` month first in
  English, `02.09.26` in German, `17/09/2026` in French. The place is `Country - City` with the country in English
  in all three. A requisition published in two languages is two addresses in the sitemap.
- **Worldline's redirect mangles what the address had encoded.** For an address with `%2B` the `Location` has a raw
  space where the plus sign was (`/job/Pune-C  -Developer-MH/305463-en_US/`), and for one with `%C3%89` the raw
  UTF-8 bytes. Seven addresses in the archive, 22 redirects in runs 3 to 14, none followed before 13 October.
- **Accenture's search hides a posting it still counts.** Run 14: `total` 92, 91 records with a path and one of
  `{"bulletFields":["R00353278","Bucharest"]}`, a posting that was listed in full the day before. The paging loses
  nothing: 97 the day before, six gone from the listing, one new, one hidden. Accenture's bullet fields hold the
  requisition and the place, CrowdStrike's the requisition alone.
- **Accenture's tenant refused runs 19 to 21 with HTTP 429** (20 to 22 October), no `Retry-After`, with the same six
  searches a run as before and every other tenant answering; its detail reads were never refused. The pause a 429
  asks for and the tenant's own pace are in the ADR-0013 addendum of 2026-10-22.

On erstegroup-careers.com the pages of the sub-sites (`/bcr/job/`, `/EBS/job/`, `/sparkasseBiH/job/`,
`/bankasparkasse/job/`, 45 of the sitemap's 385 addresses in October 2026) render the title twice, for the
desktop and the mobile layout, each `itemprop="title"`; the pages under `/job/` render it once. Until the
microdata reader took a repeated value as one, those pages read as having no title, and on 2026-10-08, when
they were the only pages a run fetched, the board failed as if its template had changed.

Heavy first passes, to be carried by the ADR-0021 cap: Société Générale 650 × 700 KB, Allianz
1749 × 530 KB, ING 734 × 865 KB of which the city pre-filter skips most.

### Embedded page state

| Employer | Mechanism | Evidence | RO |
|---|---|---|---|
| Luxoft | Server-rendered listing, `career.luxoft.com/jobs?country[]=Romania`; each card carries `data-job='{"title","subtitle","city","location","url"}'`; 15 per page with `perPage` up to 60 and `?page=N`; `page=1` redirects to the address without it; the page past the last answers 404 with no body, in every run from 3 to 33, and each page links all the pages in `ul.pagination` (ADR-0022 addendum of 2026-11-11); posting page JSON-LD | robots permits everything but four utility paths | 60 |

### Remote boards (connectable since 12 September)

| Board | Now | Relevant |
|---|---|---|
| RemoteOK | `remoteok.com/api` 557 KB, 99 jobs; the payload still requires a followed backlink; robots `Crawl-delay: 1` | 0 open to Romania or Europe |
| WeWorkRemotely | back-end category RSS, 5 items, all "Anywhere in the World" | 1 |

## New providers and mechanisms (tier 2)

| Mechanism | Sources | Request | Completeness | Evidence |
|---|---|---|---|---|
| **Workday** (ADR-0022) | LSEG `lseg/Careers` (672 total, RO 41, JVM ≥ 4); Worldpay `worldpay/Worldpay_External_Careers_Site` (185, RO 15, JVM 5); CrowdStrike `crowdstrike/crowdstrikecareers` (375, RO 13 incl. 6 remote-in-Romania, JVM 0); Accenture `accenture/AccentureCareers` (RO 97, JVM titles 0); SS&C `ssctech/SSCTechnologies` (RO 2); MassMutual `massmutual/MMROCareerSite` (RO 2) | `POST /wday/cxs/{tenant}/{site}/jobs`, `limit` ≤ 20 | `total` in the response | Pointers: lseg.com/en/careers, crowdstrike.com/careers and accenture.com/ro-en/careers link their tenants; Worldpay, SS&C and MassMutual from public board URLs. Each tenant's robots allows its site path and declares a sitemap. The country facet id for Romania, `f2e609fe92974a55a05fc1cdc2852122`, is the same on every tenant. Posting pages are plain GETs carrying JSON-LD `JobPosting` |
| **Deutsche Bank** job API (vendor BeeSite) | Deutsche Bank | `GET https://api-deutschebank.beesite.de/search/?data={json}` with `SearchCriteria` `PositionLocation.Country` = 176; country lookup `/lookup/country/lang/2`; body `/jobhtml/{id}.json` | `SearchResultCountAll` (1933 worldwide, 107 Romania) | Called by careers.db.com's own `jobplatform.js`; robots.txt on the API host answers 404 (again on 22 October, after run 21 failed to read it and called the board blocked: ADR-0013 addendum of that date) |
| **Capgemini** job API | Capgemini | `GET https://cg-jobstream-api.azurewebsites.net/api/job-search?page=&size=&country_code=ro-en` | `total` (89); full HTML description in the payload | The URL is a variable on capgemini.com/careers; robots 4xx on the API host. No answer since 21 December 2026: see *Capgemini and Vodafone, 23 December 2026* |
| **Amazon** job search | Amazon | `GET https://www.amazon.jobs/en/search.json?normalized_country_code[]=ROU&result_limit=100` | `hits` (21: Iași 9, Bucharest 6, remote 6) | Called by amazon.jobs' own search bundle; robots disallows only `/internal`. `loc_query=Romania` alone is ignored and returns US postings |
| **Oracle Recruiting Cloud** | Oracle (`eeho.fa.us2.oraclecloud.com`, site `CX_45001`: RO 30, JVM 0); Nokia (`fa-evmr-saasfaprod1.fa.ocs.oraclecloud.com`, site `CX_1`: RO 8, JVM 0) | `GET /hcmRestApi/resources/latest/recruitingCEJobRequisitions?onlyData=true&finder=findReqs;siteNumber={site},location=Romania,limit=100` | `TotalJobsCount` | One adapter for every ORC tenant. The location facet lists only the top 18 locations; filtering by location name works |
| **Avature** HTML | Siemens (`jobs.siemens.com`); UniCredit (`careers.unicredit.eu/jobsuche`) | Siemens: server-rendered `SearchJobs` with `folderRecordsPerPage` and `folderOffset`, "999+ results". UniCredit: a job sitemap — 524 unique `JobDetail` ids, all `lastmod` | Siemens' page-linked RSS stops at 20 items whatever the page size; its sitemaps list portal pages only | Siemens posting page is 1.2 MB with no schema.org; UniCredit has 62 Romanian postings, all retail banking |
| Employer HTML templates | BNP Paribas (Bucharest listing, 18 offers, JVM 2, posting JSON-LD); GlobalLogic (`location[romania][]` filter form, no schema.org); msg systems; TSS Yonder; Veridion; Sii Romania; Levi9 Romania; Gameloft; Bolt (Next.js page state, 228 postings in a sitemap) | one template each | varies | Low yield per parser; manual URL entry covers single postings |

## Candidates, with verdicts

### Blocked

| Candidate | What answers | Verdict |
|---|---|---|
| Raiffeisen Bank (cariere.raiffeisen.ro) | robots `User-agent: *` / `Disallow: /` | `blocked_by_robots` |
| Banca Transilvania (cariere.bancatransilvania.ro) | HTTP **200** with a WAF page "Acces blocat / Access denied" and a reference id | Blocked by bot protection. A 200 block page must be a parse error, never an empty listing |
| Orange Romania | careers.orange.ro does not resolve; www.orange.ro answers an F5 "Request Rejected" page | Blocked by bot protection |
| Betfair Romania | `/jobs` listing answers (18 roles); posting pages answer a Cloudflare challenge (403, "Just a moment…") | Broken since 12 September: the microdata is unreachable |
| Tremend | 202 with an empty body on robots.txt, `/career/` and the feed | Broken since 12 September |
| Cognizant | careers.cognizant.com answers 403 | Blocked |
| Stefanini | jobs2.smartsearchonline.com/Stefanini answers 403 | Blocked |
| EPAM | www.epam.com answers 403; careers.epam.com is open — see *Listing not located* | — |
| Superbet | superbet.com answers 451 from here; the Greenhouse board that search results name, job-boards.eu.greenhouse.io/superbet, now answers 404 | Unresolved |
| Arnia Software | TLS handshake fails with both OpenSSL and Schannel | Unreachable |

### Listing not located

| Candidate | What is known |
|---|---|
| EPAM | careers.epam.com: robots `Allow: /`; `sitemap.xml.gz` lists 5156 vacancies with `lastmod`, and posting pages carry JSON-LD with `applicantLocationRequirements` — but there is no city in the URL and pages are 457 KB, so the generic path would cost ≈ 2.3 GB on the first pass. The listing endpoint is fetched client-side and was not found |
| Paysafe | HiBob career site (`paysafe.careers.hibob.com`): an Angular shell; the endpoint sits in a lazily loaded chunk |
| Deutsche Telekom, Continental, Bosch, Infosys, Kaizen Gaming | Client-rendered listings; no endpoint in the markup or the main bundle |
| Accesa | robots now allows everything; SvelteKit, three postings in the server-rendered HTML, no schema.org |
| 3Pillar, HCLTech | 3Pillar's careers page has no postings in its markup; HCLTech's Romanian openings page now redirects to a blog |
| Genpact (Taleo `genpact.taleo.net`, `sgy_external_career_section`) | robots 404. The faceted-search configuration (`portalNo` 44100025334) is in the page and the search is a POST, but its body lives in a JS module. A guessed body gets **HTTP 200 with a "Career Section Unavailable" page** — the second 200-with-an-error case in this survey. Société Générale also uses Taleo, but its own site is the better path |
| Visma | A federation page linking dozens of per-company ATS boards; one Romanian posting |

### Low yield now

MassMutual Romania's Radancy site (one posting; its Workday site has two); Ericsson (Eightfold front,
641 postings, one Romanian); SmartBill, Qubiz and FintechOS (own lists, no developer roles in scope);
AgileEngine (49 remote positions, JSON-LD with `applicantLocationRequirements`, none open to Romania
in the sample); Signicat, IONOS Romania (Greenhouse EU board with nothing open), WA.Technology and
RemoFirst (empty boards).

## Job boards (layer 2, ADR-0013)

None is connected. The question was whether the evidence argues for revisiting the deferral.

| Board | robots | Listing | Complete | Terms | Relevant now | Overlap with company sources | Verdict |
|---|---|---|---|---|---|---|---|
| ejobs.ro | Posting pages allowed; result pages beyond 10 disallowed | 68 listing sitemaps, all `lastmod`, plus a sitemap of **expired** listings and an RSS feed of 497 items | Yes, through the sitemaps | Shown only in a script-driven modal; not read | ≈ 14 Java titles | Not measured: the employer is not in the page title | Deferred. The strongest technical path among Romanian boards, and an explicit expiry signal is rare; but posting pages are 1.15 MB of Nuxt state with no schema.org |
| hipo.ro | Allowed | `sitemap_lastjobs.xml`, 1731 postings with `lastmod`; posting pages carry JSON-LD | Recent postings | The terms page has no automation clause | 36 Java titles | **28 of 36** belong to ING, Société Générale, VOIS and BMW TechWorks, all already covered | Deferred. Technically tier 1, but ≈ 80% duplicates. Useful for finding employers (Eeze, Booking Holdings) |
| peviitor.ro | API unrestricted (a content-signals preamble with no signals set) | `api.peviitor.ro/v1/search/` (Solr JSON), called by the site | 37 062 jobs, 16 357 companies | Open-source project | 242 matching "java" | An aggregator of aggregators: posting links point to hipo.ro and others | Discovery aid only |
| bestjobs.eu | Allowed | Single-page application; the sitemap holds 384 postings out of a much larger board | No | — | — | — | Deferred |
| undelucram.ro | Allowed (blocks archive and Meta agents by name) | The jobs sitemap lists listing pages only; no schema.org | — | — | — | — | Deferred, unchanged |
| Himalayas | 404 (unrestricted) | Documented JSON API; `/jobs/api/search?q=java&country=Romania` gives 155 postings open to applicants in Romania, 20 per page | Per query | §30 of the site terms forbids robots and scraping of the site; the API is the documented channel | 155 (remote) | Qualysoft duplicated; the rest mostly remote employers absent from company sources | **The one board with distinct coverage for the remote intent** — see below |
| Built In | Allowed | Server-rendered Bucharest listing with `ItemList` JSON-LD; posting JSON-LD | — | Terms page not found | 25 Java on page one | LSEG posting seen | Deferred: republishes company ATS postings |
| EURES | Allowed | New portal `europa.eu/eures/portal/jv-se/`; the search endpoint is in a lazily loaded chunk | — | — | — | — | Not located |
| Working Nomads | Allowed | `/api/exposed_jobs/`, 57 jobs | — | — | 1 | — | Low |
| Remotive | **`Disallow: /api/*`** | — | — | — | — | — | Rejected: robots closes the documented API |
| Landing.jobs | `Disallow: /api/` and `/jobs/search` | — | — | — | — | — | Rejected |
| Welcome to the Jungle | Disallows every query string, `*/jobs?query=*` included | — | — | — | — | — | Rejected: search closed |
| lucrezi.ro | Allowed | Part of a network of aggregators; no schema.org | — | — | — | Aggregates other boards | Rejected |

**Conclusion.** The deferral of ADR-0013 stands. The Romanian boards mostly republish what company
sources already deliver — hipo.ro's Java postings were 80% duplicates — and the ones with content of
their own need bespoke parsing of heavy pages. The one exception is Himalayas for the remote intent:
remote-from-Romania employers seldom appear in the company list, and 155 postings is more than any
single company source offers that intent. Connecting it would be the first layer-2 source, so it is a
proposal for an ADR, to be made when the remote intent's yield from company sources has been measured.

**Himalayas, 19 October 2026.** robots.txt now disallows every `/jobs` address carrying `page=` (`/jobs*&page=`,
`/jobs/*?page=`), which closes the search's paging and nothing else: the search without `page=` and the browse feed
with `cursor=` are allowed. The search counts 253 Java postings open to Romania; the first page sorted by `recent`
held postings of the last four days. The browse feed holds 128,782 jobs. The board reads the first page only (ADR-0024
addendum of 2026-10-19).

**Superseded on 2026-09-30 by the owner's decision, ADR-0024:** coverage matters more than provenance, so boards
of many employers are sources like any other, and duplicates wait for cross-source linking. The measurements above
stay as the evidence for which boards to read first; the verdicts in the table say what each one still needs.

## Serbia, 25 November 2026

A third sweep, for remote work based in Serbia (ADR-0024 addendum of 2026-11-25). Same method; about sixty requests
to twelve hosts, three seconds apart.

| Source | robots | Listing | Postings | Verdict |
|---|---|---|---|---|
| **Joberty** (`backend.joberty.com/api/v1/jobs`) | www.joberty.com allows everything; the API host's robots.txt redirects to a sign-in page, HTML with no rules | The JSON its single-page site calls: `?pageSize=100&page=N` from 0, `totalElements`; `/api/v1/jobs/{id}` holds the text, technologies, seniority and the employer's `applyUrl`. Base64 logos make a page of a hundred about 650 KB. No publication date, only `expirationDate` | 264: Serbia 55 (22 "Remote (Serbia)"), Romania 69 (11 remote), Croatia 36, North Macedonia 23, Slovenia 4; almost all in English | Connected, whole board, own adapter |
| **HelloWorld** (helloworld.rs, Infostud group) | Allows `/oglasi-za-posao` | Server-rendered search, `?workplace[]=remote`, thirty cards a page at `/oglasi-za-posao/stranica/{offset}`, the total in the heading ("116 oglasa"). Posting pages carry JSON-LD with `jobLocationType` TELECOMMUTE and a one-sentence description of the board's own; the text is in `#fastedit_html_oglas`. A remote card's place is "Inostranstvo" (abroad) or "Rad od kuće" / "Remote" (the Serbian market). The job sitemap stopped at 23 October 2025 | 116 remote | Connected, remote search, own adapter |
| Luxoft, `country[]=Serbia` | as for Romania | as for Romania | 23, about twenty "Remote Serbia", two Java lead roles | Connected |
| Himalayas, `q=java&country=Serbia` | as for Romania | first page only | 173, most open to Europe and so duplicating the Romanian search; a few open to Serbia alone | Connected |
| Endava, SmartRecruiters `keyword=Serbia` | as for Romania | as for Romania | 5 | Connected |
| Libertex Group, Workable `libertexgroup` | as any Workable board | whole board | 23, remote roles open to Serbia among other countries | Connected |
| Infostud (`poslovi.infostud.com/remote`) | Allows the search pages; closes `/?*` and `/search/*` | Next.js pages; a job sitemap of 2663 pages of every trade, each with that day's `lastmod` | 30 a page, mostly sales and support | Not connected: its technology postings are HelloWorld's |
| Startit (startit.rs) | Allows | The declared sitemap lists four landing pages | — | Listing not located |
| JetBrains | Allows `/careers/` | Client-rendered, no endpoint in the page | — | Not located; its remote roles in Serbia reach Joberty |
| HOOLOOVOO, Modirum Platforms | Workable, Teamtailor | — | one open application; Microsoft stack only | Not connected |

## Capgemini and Vodafone, 23 December 2026

**Capgemini's job API stopped answering.** It read whole until 15 December and timed out in the four runs of
21 to 23 December: the connection opens and nothing comes back, `robots.txt` included. capgemini.com still declares
the same address, so there is no new one to move to. The board is disabled.

**Its careers site is read instead**, `careers.capgemini.com/sitemap.xml`, by the generic sitemap adapter:

- The pointer is the company's own data: the apply links of all 193 postings recorded from the API lead there.
- `robots.txt` allows `/job/`; `/services/`, `/applybutton/` and a few others are closed.
- SuccessFactors Recruiting Marketing, legacy namespace: 6346 job URLs worldwide, all with one `lastmod`
  (19 December), about 115 naming a Romanian city. `JobPosting` as microdata, the place as `streetAddress`
  ("Bucuresti, RO").
- The first fill took four passes at five hundred posting pages each: the URL pre-filter learns a place only from
  pages already read. After them 114 of the 115 Romanian addresses were read, all stating RO, and 4997 addresses
  were left unasked.

**Vodafone's sitemap re-dates every address weekly** (12 December, then 19), so every page counts as changed. With
no country in the board's scope, its 1188 pages (51 naming a Romanian city, most of the rest in Germany, India and
the United Kingdom) never fitted into one run's cap of two hundred, and some postings were weeks behind. The board is
now narrowed to Romania. What that gives up, measured on the recorded postings: none abroad stated a remote reach
that includes Romania, Europe or the world; two stated nothing.

## Corrections to the target list

| Entry | Problem | Correction |
|---|---|---|
| LSEG — careers.lseg.com | The host has no address record | lseg.com/en/careers → Workday `lseg/Careers` |
| Playtech — playtech.com/careers | 404; no careers link on the home page | playtechpeople.com → SmartRecruiters `Playtech` (Romanian postings are live-casino studio roles) |
| Metro Systems — metronom.com/careers | Redirects to wipro.com | careers.metro.digital (sitemap + JSON-LD) |
| Sii Romania — sii.ro | No address record | SII Romania (SII Group, not Sii Poland): siiromania.ro/jobopportunities/; applications go through LinkedIn and Java roles require French |
| Yonder — tobeyonder.com | Does not resolve | TSS Yonder, tss-yonder.com/job (eight roles) |
| Fortech — fortech.ro | Does not resolve | Acquired by GlobalLogic in February 2023; covered by GlobalLogic |
| Cognizant Softvision — cognizantsoftvision.com | Now redirects to an unrelated site | careers.cognizant.com (403 to us) |
| eMAG — careers.emag.ro | Redirects to the shop's home page | No careers site found |
| TypingDNA, MultiversX | The careers pages redirect to the home page and to a developer hub | No listing |
| Druid AI | The careers page lists LinkedIn postings only | Not accessible (ADR-0013 §7) |
| Cegeka | `/en/careers` 404; the jobs site covers Belgium, the Netherlands and Germany | No Romanian jobs section |
| Endava — careers.endava.com | Redirects to endava.com/careers | SmartRecruiters `Endava` |
| Signicat, Amdaris, FlowX.AI, AgileEngine | `/careers` pages 404 or redirect | Boards still answer; FlowX.AI and AgileEngine link theirs from the home page |
| Paysafe, Bitdefender, Deutsche Bank, FintechOS | "No vendor signature" on 12 September | Paysafe: HiBob, endpoint not found. Bitdefender: Greenhouse. Deutsche Bank: BeeSite API. FintechOS: its own WordPress list |
| Raiffeisen — raiffeisen.ro/cariere/ | 404 | cariere.raiffeisen.ro, which robots closes |

## What changed since 12 September

- **SuccessFactors is not a dead end.** Its Recruiting Marketing sites (Vodafone, NTT DATA, BCR,
  Worldline) publish complete sitemaps with `lastmod`, and three of the four put `JobPosting` in
  microdata. Worldline was filed under Radancy; it belongs to this family.
- **Phenom is not a dead end either.** Allianz and Adobe publish job sitemaps and JSON-LD.
- **Avature is per tenant.** UniCredit publishes a job sitemap; Siemens does not.
- **Workday's trap moved.** `limit` above 20 now returns **HTTP 400**, where ADR-0022 recorded 200
  with zero postings. Workday tenants also declare sitemaps, but LSEG's holds exactly 100 URLs with
  no `lastmod` against 672 open postings: a sitemap can be capped.
- **SmartRecruiters has a JSON listing** after all (`sr-jobs/search`), capped at 100 per query with
  `offset` ignored. `careers.smartrecruiters.com/robots.txt` now answers 200 with the application's
  HTML, which holds no rules.
- **Greenhouse EU**: `boards-api.eu.greenhouse.io` no longer resolves, and `boards-api.greenhouse.io`
  serves boards hosted in the EU.
- **Luxoft** replaced its single embedded JSON array with per-card `data-job` attributes and
  pagination. Past its last page it answers 404, never an empty page: read as an error, that kept the
  listing truncated for thirty-one runs (ADR-0022 addendum of 2026-11-11).
- **Betfair** and **Tremend** now answer bot challenges; **Accesa**'s robots.txt stopped closing
  `/api/` and `/_next/`.
- **ING** grew from 697 to 734 postings; UiPath's full payload holds 104 postings, 18 of them in
  Romania.

## What the research changes in the design

1. **A sitemap's completeness is established per source, not assumed** (ADR-0021 §1 needs an addendum).
   LSEG's Workday sitemap is capped at 100 URLs; bestjobs.eu's sitemap holds a fraction of the board.
   The adapter declares completeness only where the count is corroborated. Parsing has to accept the
   legacy Google namespace and gzip-compressed sitemaps. ejobs.ro's sitemap of expired listings is a
   positive disappearance signal worth modelling if that board is ever connected.
2. **Workday answers the silent cap with 400 now** (ADR-0022 addendum). The rule "zero postings from a
   valid response is a parse error" stays. Accenture's `total` read exactly 2000, which looks like a
   display cap; paging stops on a short page, not on `total` alone.
3. **HTTP 200 does not mean content.** A WAF page (Banca Transilvania), an F5 rejection page (Orange)
   and Taleo's "Career Section Unavailable" all arrived as 200. Under ADR-0013 §3 each must be a parse
   error. ADR-0014's candidate verdicts need "blocked by bot protection" beside `blocked_by_robots`, and
   the verdict is evidence, not a state the fetcher infers.
4. **SmartRecruiters moves from CSS selectors to a JSON listing plus HTML pages** (ADR-0013's extraction
   table cites it as the CSS example). A query-scoped listing is complete only for its query and only
   below the cap. The same holds for any source whose listing is a search, so scope and completeness
   travel with the request descriptor.
5. **Tier-2 work now has targets:** Workday (≈ 170 Romanian postings across six tenants), Oracle
   Recruiting Cloud, and three single-employer JSON APIs (Deutsche Bank, Amazon, Capgemini). Each
   endpoint was found in the employer's own page code, which is the ADR-0013 §6 argument in practice:
   behind every rendered page in this survey there was a structured source.
6. **robots.txt grew a new field.** `api.peviitor.ro` serves a content-signals preamble
   (`search`, `ai-input`, `ai-train`) without setting any. The fetcher's robots parser ignores unknown
   lines as RFC 9309 requires; honouring a `search=no` signal would be a policy decision for ADR-0013.
