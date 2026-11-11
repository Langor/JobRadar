# ADR-0022. The fetch contract is a request descriptor, not a URL

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Extends ADR-0002 and the extraction table of ADR-0013; follows ADR-0005, ADR-0014

## Context

ADR-0002 phrased Harvesting's single capability as *fetch this address politely, as part of this run*.
That wording assumes GET.

The Workday family breaks the assumption. Its public job board is served by the site's own JSON API:

```
POST https://{tenant}.wd{N}.myworkdayjobs.com/wday/cxs/{tenant}/{site}/jobs
Content-Type: application/json

{ "appliedFacets": {}, "limit": 20, "offset": 0, "searchText": "" }
```

Pagination is `offset` incremented by `limit` until the `total` in the response is reached. Taleo's
public career section search behaves the same way — a POST with a JSON body.

There is a trap in it worth recording: **asking for `limit` above 20 returns zero postings with HTTP
200 and no error.** A naive adapter concludes "this company is not hiring", which is exactly the silent
failure ADR-0013 forbids and exactly the false conclusion that made slug guessing unacceptable in the
first place.

Workday matters because it carries a large part of the corporate segment. No Workday tenant was found
among the current target employers during the September 2026 sweep — a vendor grep matched the word
"Workday" on Endava's site, but that was plain text, not a board — so this is not urgent. The reason to
decide now is different: the shape of the contract between the two contexts is the most expensive thing
to change later, and a GET-only contract would have to be widened across the boundary the moment the
first such source appears.

## Decision

Harvesting accepts a **request descriptor**: method, URL, headers, optional body, plus the politeness
and conditional-request policy. Not a URL.

Consequences that follow immediately:

1. **The archive stores the request, not only the response.** A snapshot is meaningless for replay if
   the body that produced it is unknown, so the fetch page row records method and request body
   alongside the response headers. Content addressing still applies to the response body.
2. **Retries stay restricted to idempotent failures.** A POST used purely as a query is safe to retry,
   but that is a property of the specific source, declared in the registry rather than assumed from the
   method.
3. **`limit` and page size belong to the adapter**, which knows the provider's quirks, including caps
   that silently return nothing.
4. **Zero postings from a structurally valid response is a parse error**, not an empty board — the
   ADR-0013 rule, with Workday's `limit` cap as the concrete case it was written for.
5. **robots.txt is evaluated per tenant host at connect time.** Every Workday tenant is its own host
   with its own robots file, so a candidate source is probed and recorded before it is activated
   (ADR-0014).

No Workday or Taleo adapter is written yet. This ADR fixes the contract so that writing one later is
tier 2 work — an adapter plus fixtures — rather than a change to the boundary between the two contexts.

## Consequences

Positive:

- A whole class of sources becomes tier 2 instead of tier 3, at the cost of two extra fields in one
  descriptor.
- Replay stays honest for query-by-POST sources, because the request is archived with the response.
- The silent-zero trap is documented where an implementer will read it, with the rule that catches it.

Negative, accepted:

- The descriptor is slightly more than the minimum the current eight providers need, which is a small
  amount of unused generality — justified only because it sits exactly on a context boundary.
- Idempotency of retries becomes per-source configuration rather than a property derived from the HTTP
  method.

## Addendum, 2026-09-13: the three timeouts, named, and the rest of the descriptor

ADR-0002 and ADR-0012 speak of "the three explicit HTTP timeouts" without naming them. The descriptor
names them, because a timeout nobody can name is a timeout nobody can test.

| Timeout | Bounds | Why it is separate |
|---|---|---|
| `connect` | establishing the TCP connection and the TLS handshake | A host that does not answer at all is given up on in seconds, long before a slow but live board would be |
| `response` | from sending the request until the response headers arrive | Catches a server that accepts the connection and then stalls — the usual failure of an overloaded career site |
| `total` | the whole exchange, including reading the body | A body that trickles in byte by byte defeats both of the others; without a total bound one source can hold a run hostage |

`connect` and `response` must each fit inside `total`, or they would never fire; the descriptor rejects
anything else when it is constructed. The values travel with the request rather than living in global
configuration, because a large board that legitimately streams half a megabyte needs a different `total`
from a feed of ten items — and that is provider knowledge, which ADR-0002 puts in the adapter.

Settled together with the timeouts:

- **Methods are GET and POST, and only POST carries a body.** Another method is a new enum constant, not
  a change to the boundary.
- **Harvesting owns some headers.** `User-Agent` (ADR-0013 §8: honest identification, never
  impersonation); `If-None-Match` and `If-Modified-Since`, which come from the descriptor's validators so
  that there is one path to a 304, not two; and the framing headers `Host` and `Content-Length`. A
  descriptor that sets any of them is rejected, as is a header value containing a line break.
- **The result never carries the body.** A fetch returns an outcome and a reference to the archived
  snapshot; the bytes are reachable only through the archive. ADR-0002's second rule becomes structural:
  an adapter cannot parse the in-flight response, because it never receives it.
- **The result is a closed set of cases:** archived, not modified, not found, blocked by robots, failed,
  skipped. A switch over it is checked for exhaustiveness by the compiler. The attempt-level outcomes
  `ok_full`, `ok_partial` and `parse_error` are deliberately absent: completeness is the adapter's verdict
  over a whole attempt, not a property of one request.

## Addendum, 2026-09-29: what building the transport settled

Measured before writing it, on JDK 25.0.4.1 against local sockets: the JDK client's connect timeout
covers the TLS handshake as well as TCP — a server that accepts and never speaks produced
`HttpConnectTimeoutException` after the connect timeout — while its request timeout ends when the
response headers arrive. A body trickling in for six seconds was read to the end under a one-second
request timeout. So `connect` and `response` map onto the client, one client per distinct connect
timeout, and `total` is a deadline Harvesting keeps over the whole exchange, cancelling it when it
passes.

Settled with it:

- **Compression is Harvesting's.** It sends `Accept-Encoding: gzip`, decompresses, and archives the body
  decompressed, as ADR-0003 requires. `Accept-Encoding` joins the headers a request may not set, or an
  adapter could have compressed bytes archived as if they were the body.
- **A body has a cap**, 16 MB by default, applied before and after decompression. Past it the exchange is
  abandoned with the new error kind `body_too_large`, so neither an endless stream nor a compressed bomb
  can exhaust the heap within the total timeout.
- **Redirects are followed by Harvesting, not by the client,** up to five, and only for GET. Each hop is a
  page of its own and passes robots.txt and its host's limit, so a redirect to another host is no way
  around either. Following a redirect of a POST would ask a different question, so it fails instead.
- **HTTP/1.1 is pinned**, so production and the tests speak the same protocol.
- **A fetch runs outside any database transaction.** Each exchange is recorded in its own short
  transaction after the network has answered; a caller's transaction around a fetch would be held open
  for as long as the network takes, and a parse failing later in it would roll the archive back
  (ADR-0006). The fetcher refuses to run inside one rather than relying on callers to remember.
- **Validators come from the archive.** An adapter asks for the validators of the last successful
  response to the same request, and a 304 points at that response's snapshot. Validators with no archived
  response behind them are refused before anything is sent.

## Addendum, 2026-09-30: repeatability is the adapter's declaration; Workday measured

**Point 2 said a POST's repeatability is declared "in the registry". It is declared by the adapter**, on each
request, which the descriptor already carries as `retryable`. Every query-by-POST source the second sweep found —
Workday, Taleo, the EURES search — is a pure query for every tenant, so repeatability is provider knowledge with no
per-source variation to store; a registry column nobody would ever set differently was not added.

**Workday, measured on real tenants.** A `limit` above 20 now answers HTTP 400 rather than 200 with zero postings;
the rule of point 4 stands for whatever the next silent cap looks like. One tenant reported a total of exactly
2000, which looks like a display cap, so paging stops on a short page rather than on the total alone. The country
facet id for Romania is the same on every tenant. Tenants declare sitemaps, but they are capped at a hundred
entries (ADR-0021 addendum), so the POST listing is the complete one. Six target employers now sit on Workday, so
the adapter is tier 2 work with targets.

## Addendum, 2026-10-01: Workday's country facet is found, not assumed

The country facet id for Romania is the same on every tenant, but the name of the parameter it goes into is not, and
the facets come nested — country and city under one location group. The adapter's first request is unnarrowed, and
the parameter is taken from its answer: the facet whose parameter names a country, and in it the values whose
descriptor is a country of the board's scope. A tenant with a country facet and no posting in those countries today
reads its first page as a partial listing, never as an empty board. A posting's detail comes from the same JSON
service, `/wday/cxs/{tenant}/{site}{externalPath}`, whose `startDate` is the publication date.

## Addendum, 2026-10-05: a posting Workday's search counts and does not show

Run 7 lost CrowdStrike's board to one record of its Romanian search: `{"bulletFields":["R29780"]}`, with no title, no
`externalPath`, no place and no date, beside thirteen ordinary records under a `total` of 14. In runs 3 to 6 the same
requisition was an ordinary posting with a page. The archive holds 124 search pages of six tenants from runs 2 to 7,
2153 records, and two of them have this form; the other was on SS&C's unnarrowed first page, which with a country
facet is read only for the facet. No record has a title without a path. It looks like the search's answer for a
posting being withdrawn or edited: still counted, no longer shown.

Decided:

- **Such a record is skipped, and the listing that held it is partial.** It is one of the postings the total counts and
  nothing says which, so absence from that listing proves nothing (ADR-0005 rule 1). The verdict is explicit, as for a
  page that brought no body: counting would give it here, 13 shown of 14, but a total of 2000 is read as the display
  cap and would call such a listing whole.
- **The record is recognised narrowly:** neither a title nor a path. A record with a title and no path is still a
  structure the adapter does not know and fails the listing (invariant 11), and a page of nothing but hidden records is
  still the silent zero of point 4.
- **Collecting judges nothing.** It fetches the page of every posting that has one and passes over the rest; the verdict
  is the parse's alone. That is why run 7 archived the page of a posting published that day although its parse failed,
  and a re-parse could read it.

Rejected:

- **Failing the listing**, as before: one hidden posting took down the whole board, and would every run for as long as
  it stays hidden.
- **Reading the listing as complete without it:** R29780 would gather a missing streak and be `GONE` after three runs
  while the search still counts it.
- **Matching the record to a known posting by its requisition number.** The number is in `bulletFields` and at the end
  of the path, but what `bulletFields` holds is each tenant's choice — the place and the requisition at Worldpay, the
  requisition alone at CrowdStrike. That is guessing (invariant 13).

The cost: while a hidden posting stays in a tenant's listing, none of that tenant's postings can reach `GONE`. It is an
open thread in `docs/design/deferred.md`; the targeted checks of ADR-0005 rule 3 would answer it.

## Addendum, 2026-10-13: a redirect that was not followed, and a hidden posting that can be told

Run 14 left two things about reading what the transport recorded.

### A redirect is paired only with the page it leads to

A redirected request is several recorded pages, and the archive read them back as one request by taking every redirect
with the page recorded next. That holds only while the redirect was followed. One careers site answers an address that
held an encoded plus sign, or an encoded accented letter, with a `Location` of raw spaces or raw UTF-8: no address could
be made of it, the fetcher refused the hop, and the page recorded next belonged to the next request. Read back, the
refused request was answered by its neighbour's page. Seven postings of that board were described by other postings'
pages, a different one each time the page was read, in twenty content versions since run 3; the neighbour lost its own
answer. Nothing failed, so nothing showed it but a posting whose title did not fit its address.

Decided:

- **A page continues a request only when the redirect before it leads to it:** a GET of the address the redirect's
  `Location` resolves to. A redirect that was not followed — its target no address, disallowed by robots.txt, or one hop
  too many — is the last page of its request and the answer it got. The rule is `RecordedPage.leadsTo`, and the address
  is computed by `RedirectTarget`, which the fetcher follows redirects with too, so the two cannot disagree. Measured on
  the archive: 2269 redirects that were followed pair as before, and the 22 that were not no longer take another answer.
- **The fetcher follows a `Location` a browser would follow.** What may not stand in an address is percent-encoded: the
  ASCII characters a URI refuses, and a byte of raw UTF-8 that arrives as a control character or a no-break space (a
  header's bytes are read as Latin-1, so a character up to 0xFF is the byte the host sent). Only a `Location` a URI
  refuses is changed, and one it accepts not at all: the archive holds the addresses of the redirects followed so far
  as they were asked, and encoding those would make every one of them stop pairing. Where one byte of raw UTF-8 must
  be encoded, every byte above ASCII in that `Location` is: run 15 encoded only the refused byte of an "É", and the
  host answered 400 to half a letter; asked whole, as `%C3%89`, the same address answers 200.
- **No column says which request a page belongs to.** It would be explicit and blind for everything archived so far; the
  `Location` is already recorded with each redirect, and re-reading old attempts is the normal path (invariant 2).

The content versions read from a neighbour's page are not history worth keeping: they are a parse of the wrong body.
They were removed from the one database there is, by hand and with the owner's say, so that the postings are read again
as new.

### A hidden posting is told by what the board already holds

The addendum of 2026-10-05 made a listing that holds a hidden record partial, and rejected matching the record's
requisition number to a known posting as guessing. Its stated cost came due: in run 14 Accenture's search counted 92,
showed 91 and one hidden record, and six postings that had left the listing could not start towards `GONE`.

What was rejected was reading `bulletFields` as a requisition number, since what they hold is each tenant's choice. That
stands. What is decided now reads nothing into them:

- **The adapter offers each bullet field of a hidden record as the ending of a path** (`_R00353278`, and `_Bucharest`
  where the tenant puts the place there too), and counts the record towards the total. It still judges nothing else: a
  listing short of its total even with its hidden records is truncated as before.
- **The interpretation commit looks for the one posting of the board each record fits.** When every hidden record fits
  exactly one, the listing is evidence for all the others, and the posting it withholds is left exactly as it was:
  not observed, not confirmed, not counted missing (invariant 3 for that one posting). A path ends with its requisition
  after the last underscore, so a place never fits one.
- **A record that fits no posting, or two, settles nothing,** and the listing stays partial: a posting hidden before it
  was ever seen cannot be told from one the tenant's fields do not name, and calling the listing whole would let the
  wrong posting gather a missing streak. This is a test against identifiers already recorded, not a guess
  (invariant 13); anything it cannot decide keeps the behaviour of 2026-10-05.
- **The board's outcome says how many postings were counted and not shown,** whichever way that turned the verdict.

Still open, in `docs/design/deferred.md`: a hidden record of a posting never seen keeps its tenant's listing partial for
as long as it stays.

## Addendum, 2026-11-11: where a listing that states no total ends

Luxoft's listing states no total, and its adapter ended it at a page that added no posting. The site has never sent
such a page. In every run archived, 3 to 33, the page past the last answered 404 with no body, the adapter read that as
a page it could not read, and the listing was `partial_truncated` thirty-one times. A truncated listing is no evidence
of absence (invariant 3), so no posting of the board ever started towards `GONE`: on 11 November 180 were active, 92 of
them last confirmed more than three days before, the oldest on 30 September. Nothing failed, and the report showed
closed postings as open, marked only "not confirmed for 20 days".

Decided:

- **A 404 for the page asked right after a page that held cards ends the listing.** It is the site's own answer that
  there is no such page, and the only end it has ever shown. A page that adds no posting still ends it too.
- **Any other answer there ends nothing:** a 5xx, a 429, a page never asked for. Those are errors, and the listing stays
  truncated as before.
- **The 404 is refused where the last page read contradicts it.** Each page carries its pagination, and a page that
  links a later one says the listing goes on. The pagination is read only to refuse an end, never to declare one: if
  its markup changes it links nothing, and the adapter falls back to the 404 alone rather than to a listing that can
  no longer end. Rejected: taking the pagination as the statement of the last page and not asking past it, which saves
  a request a run and rests completeness on markup a single-page listing may not carry.
- **A rule that ends a listing is written from an end the archive holds.** The old rule came from the first probe of the
  site and its test from a fixture that repeated a page; neither was what the site does.

So that the next listing of this kind is seen in a week, not in six:

- **A board's outcome says for how many runs in a row its listing was cut short,** from two up, the count stopping at
  the thirty attempts looked back (`FetchAttempts.truncatedInARow`).
- **The report's notes name the boards cut short in each of their last five runs or more.** One truncated listing is a
  host's bad day; five in a row is a listing whose end is not recognised, or a hidden record that fits no posting
  (the thread left by the addendum of 2026-10-13). A report rebuilt from the archive polls nothing and carries no such
  note.

No repair of the data is needed: the first complete listing starts the missing streak of every posting it does not
show, and three complete listings end them (ADR-0005).
