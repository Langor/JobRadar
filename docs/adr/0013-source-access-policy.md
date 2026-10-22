# ADR-0013. Source access policy: extraction leverage, loud failure, no headless, no LinkedIn

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately, replacing the original "public JSON/XML endpoints only" rule

## Context

The original constraint was "HTTP and public JSON/XML endpoints only, no headless browser, never
LinkedIn". Investigation showed the rule was both too strict and too loose in the wrong places.

Evidence gathered by direct probing (2026-09-12):

- `api.smartrecruiters.com/robots.txt` disallows everything for everyone, with an explicit
  `Allow: /v1/companies/` for LinkedInBot only. `careers.smartrecruiters.com` serves no robots.txt at
  all (404), so it is unrestricted — but it exposes no JSON: the board is HTML, its pagination
  endpoint returns HTML fragments, and posting pages carry no JSON-LD.
- `career.luxoft.com` permits everything except four utility paths. Its Romania listing is
  server-rendered and embeds a JSON array of postings; posting pages carry schema.org `JobPosting`
  as JSON-LD with `datePosted` and `employmentType`. The earlier note "Luxoft is a JS shell" was about
  the locations page, not the jobs listing.
- `betfairromania.ro` publishes schema.org `JobPosting` as **microdata**, not JSON-LD.
- `tremend.com/career/feed/` is a WordPress RSS feed with `content:encoded` and `pubDate` — and only
  ten items, so it is structurally incomplete by design.
- RemoteOK offers a public JSON API whose payload states a mandatory attribution condition: a
  followed link back.
- Several sites (Logifuture, Luxoft, RemoteOK) now block AI crawlers by name — GPTBot, CCBot,
  ClaudeBot and others — while leaving `User-agent: *` unrestricted.

## Decision

**1. Extraction mechanisms, in descending order of leverage:**

| Mechanism | Leverage | Examples |
|---|---|---|
| Structured ATS feed (JSON/XML) | one parser, hundreds of companies | the eight ATS providers |
| schema.org `JobPosting` on the page, as JSON-LD **or microdata** | one parser, any site that publishes it | Luxoft, Betfair; also the manual-URL path |
| RSS/Atom feed | one parser, any site that publishes one | Tremend, WeWorkRemotely |
| Embedded JSON page state | one parser per site, structured extraction | Luxoft listing |
| CSS selectors over markup | one parser per template | SmartRecruiters |

**2. The selection criterion is expected relevant vacancies per parser, not companies per parser.**
A bespoke parser for one employer is justified when that employer is a large share of the observed
market: Luxoft alone was eight of twenty-six vacancies in the September 2026 market survey.

**3. An adapter must fail loudly.** When anchor structures are present but zero postings are
extracted, or the reverse, the outcome is a parse error — never an empty listing. An empty listing is
evidence of disappearance under ADR-0005, so a silent selector failure would bury live vacancies.

**4. Completeness is a declared property of the source kind.** RSS feeds and top-of-board feeds are
structurally incomplete; that flag reaches the UI and the report, and absence in such a source never
counts towards disappearance.

**5. Terms of use are stored with the source and honoured.** RemoteOK's followed-link-back requirement
is an interface obligation, not a footnote.

**6. No headless browser — reformulated.** Not "browsers are forbidden" but: *a rendered page almost
always has a structured source behind it* — embedded JSON, an XHR endpoint, or schema.org markup.
Headless is a way of avoiding the search for it. Luxoft proved the point. Additional costs if one were
introduced: Chromium would be the largest memory consumer on the VPS next to Postgres, Elasticsearch
and the JVM, for a once-daily run; tests become slow and flaky, and the readability of the test suite
is load-bearing for this project; and the archive loses its meaning, because a rendered DOM is a
derived artifact of executing third-party JavaScript at a point in time, not evidence of what the
server answered. If a genuinely important source ever has none of the three structured paths, that is
a separate decision with its own ADR, not an already-open door.

**7. LinkedIn is not accessed in any form.** Reasons, in order of weight:
   - Job data sits behind authentication, so scraping runs under the owner's own session. The cost of
     an error is losing the account during a job hunt — the channel recruiters use to make contact.
   - The binding constraint is contract, not statute. hiQ v. LinkedIn is often cited as permission to
     scrape public data; on the CFAA claim the Ninth Circuit did side with hiQ, but hiQ lost on breach
     of the user agreement, and the case ended in an injunction and settlement in 2022.
   - Half of the target market is banks and financial institutions. A public LinkedIn scraper in a
     candidate's repository reads as a judgement question to a compliance-minded reviewer. The
     explicit README paragraph explaining the refusal is worth more than the data.
   - Anti-bot detection turns it into an arms race that becomes the project.
   - The data is low value here: LinkedIn Jobs largely duplicates the same ATS postings plus agency
     reposts — exactly the noisy layer the ATS-first method exists to avoid.

**8. Identify honestly.** The User-Agent names the project as a personal job-search agent and carries
a contact address (supplied by configuration, never committed). No browser impersonation. Where a site
blocks AI crawlers by name we are not those agents, but the spirit of the signal is respected through
conservative rates and honest identification.

## Consequences

Positive:

- Coverage of the September 2026 market survey rises from two of twenty-six vacancies to sixteen,
  without a browser and without violating any robots directive.
- One generic schema.org adapter covers an open-ended set of career sites, including manual URL entry.
- The refusals — LinkedIn, headless — are defensible in an interview because they rest on reasons,
  not on taste.

Negative, accepted:

- One adapter (SmartRecruiters) rests on CSS selectors and will break more often than the others.
- Microdata and JSON-LD both need support, which is more work than either alone.
- Attribution obligations create a coupling between a source and the presentation layer.

## Addendum, 2026-09-29: the User-Agent carries no contact

Point 8 said the User-Agent carries a contact address, supplied by configuration. It does not. The
header is `JobRadar/0.1 (personal job-search agent)`: the project names itself and says what it is, and
nothing more — no address, and no link to the repository.

The reason is the owner's exposure. Every request of every run sends the header to third-party hosts
and into their logs, so a contact in it is a personal address handed to everyone the tool reads. For a
personal tool that is a cost with no matching benefit: a site that objects says so in its robots.txt,
which is honoured, and the rates are conservative whatever the header says.

What point 8 was for still holds. The agent is never a browser and never another crawler, and the
product token `JobRadar` is stable, so a site can address a robots.txt group to it by name. Only the
channel for a site to write back is given up.

## Addendum, 2026-09-30: completeness is how a listing is built; 200 is not content

**Completeness (point 4) follows how a listing is built, which is provider knowledge.** The second source sweep
found the kind of a source too coarse: Teamtailor is a structured ATS feed and serves only the top of a board,
a Workday tenant's sitemap stops at a hundred entries, and SmartRecruiters' JSON listing answers at most a hundred
postings per query. So the default comes from the adapters, per provider and kind, and a board may declare itself
*less* complete than that default, never more. The asymmetry is deliberate: a false "complete" turns live
vacancies into `GONE` without a trace (invariant 3), while a false "incomplete" only keeps a vacancy unconfirmed
for longer, visibly. Each attempt is still judged by its adapter, which compares what it received with any total
the listing states.

**SmartRecruiters reads a JSON listing.** Point 1 cites it as the CSS-selector case. Its job search serves JSON
(`jobs.smartrecruiters.com/sr-jobs/search`), capped at a hundred per query with `offset` ignored, so a listing is
a query narrowed to its scope; only the posting page remains HTML.

**An HTTP 200 can carry a refusal.** A WAF block page, a load balancer's "Request Rejected" and Taleo's "Career
Section Unavailable" all arrived with status 200. Under point 3 each is a parse error, never an empty listing.

The layer-2 deferral of job boards and aggregators is superseded by ADR-0024.

## Addendum, 2026-10-01: pace set for collection, terms of the boards read

**Pace.** The owner puts the efficiency of collection before conservative pacing: the default delay per host is one
second, where the research used three, with one request at a time per host and hosts in parallel. robots.txt and its
`Crawl-delay` remain a floor that configuration cannot lower, and identification stays honest (point 8).

**Terms (point 5), read before the first request.** Himalayas' API page asks for a link back to the posting on
Himalayas and a mention of Himalayas as the source, and forbids resubmitting its postings to other job sites; the
report links every posting to its Himalayas page and names the board, and nothing is resubmitted. peviitor.ro
publishes no terms, on its site or in the repository of its API. Both are recorded with the source.

## Addendum, 2026-10-22: a robots.txt that could not be read

Run 21 found Deutsche Bank's board `blocked_by_robots`, and the log said robots.txt disallowed the search. It did not.
Read by hand the same morning, robots.txt on the API host answered 404, as it did when the source was researched: there
is no file, so nothing is disallowed. At 06:50 the run's own read of it had met no usable answer (a 5xx, a 429 or no
answer; nothing kept which), and RFC 9309 makes such a file "disallow all". The run 20 answer, "no file", had expired a
few minutes earlier, and only an expired *file* was kept through a failed read, so one failed read closed the host whole.

Decided:

- **A host's last answer stands while robots.txt cannot be read**, whether it was a file or that there is none: RFC
  9309 allows a cached copy while the file is unreachable, and "no file" is as much the host's answer as a file is. It
  stands for the hour after which an unreadable file is asked for again, as before. Only a host never heard from is
  closed whole.
- **That refusal is not a block.** The fetcher answers `RobotsUnreadable`, the attempt reads `transient_error` with
  "robots.txt of <host> could not be read", and the source's `robots_state` is left as it was. Neither outcome is
  evidence of absence (invariant 3); what changes is that Coverage no longer tells the owner a host closed what it never
  closed.
- **The gate logs what the read met**, a status or the transport's detail, since the cache keeps only what it came to.

Rejected:

- **Retrying the read within the fetch.** With the last answer kept, a failed read costs only a host never read before,
  and a host that cannot answer robots.txt is unlikely to answer the request after it.
- **Treating "no file" as allowing everything for good.** A host can publish a file at any time; the answer is trusted
  for the usual day and kept through failures only, as a file is.

## Addendum, 2026-10-22: a 429 that names no pause

Accenture's ATS tenant answered HTTP 429 in runs 19, 20 and 21, after answering every run before. What the archive
shows:

- **No `Retry-After`** in any of the three. The answers carry `server: cloudflare` and a `cf-ray`, and also the ATS's
  own request id and session cookie and a JSON content type, so they passed through the ATS's application; which of
  the two refused cannot be told, since the bodies of answers other than 2xx are not archived.
- **Our traffic did not change.** Every run sends six search requests to the tenant (one without a filter, to find the
  country filter, then five pages of twenty) and a detail read per posting not yet described; at the same hour of the
  day; and the five other tenants of the provider, on other hosts, answered every request. Detail reads were never
  refused: run 19's three, sent right after its 429, answered 200.
- **The refusals began before they showed.** A retried exchange is logged, not archived, but the gaps between pages
  show it: none in run 18; 2.3 to 6.5 seconds in run 19, the retry's two- and four-second waits, so nearly every search
  met a 429 before passing. Run 20's first request of the day met three in a row; run 21's first passed after about ten
  seconds, its second did not.

Not known: whether the provider tightened a limit for that tenant's cluster, or counts other traffic from the same
address. A refusal of the first request a day after the last run is not explained by our pace alone.

Decided:

- **A 429 that names no pause holds the host back for a configured one** (`jobradar.harvest.fetch.retry.rate-limited-
  pause`, 30 seconds), for every caller, as a `Retry-After` of that length would. Before, the request was repeated
  after the retry's own two and four seconds, barely slower than the traffic that was refused, and the next request of
  the run was not slowed at all. A 5xx keeps the retry's own waits: it says the host failed, not that it is asked too
  much.
- **The owner sets the tenant's pace**: its board declares `politeness: { delay-ms: 10000 }`, which spreads the six
  searches over a minute. The default stays one second (addendum of 2026-10-01).
- **A 429 stays no evidence** (invariant 3): on the first request the attempt is a `transient_error`, in the middle of
  a search the listing is `partial_truncated`. Both are tested through a whole scan.

Rejected:

- **Skipping the request that finds the country filter** by reusing the one found before: it saves one request in six,
  the refusals reached the first request anyway, and it would take back the ADR-0022 addendum of 2026-10-01.
- **Archiving the body of a 429** to learn who refused: it changes what the archive keeps for one diagnosis. Worth it
  only if the refusals go on at the slower pace.
- **Anything that avoids the limit** rather than meets it: another address, another identity, spreading the reads over
  hosts. A 429 is the host asking for less traffic.
