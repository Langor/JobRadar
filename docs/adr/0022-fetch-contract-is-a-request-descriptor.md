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
