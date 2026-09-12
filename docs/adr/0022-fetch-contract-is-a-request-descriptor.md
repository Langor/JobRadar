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
