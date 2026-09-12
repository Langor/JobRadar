# ADR-0020. Explicit memory budget; compose in production, k3s manifests validated in CI

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately
- Follows: ADR-0007, ADR-0019

## Context

The target machine is an 8 GB VPS **shared with other lightweight applications**, so the realistic
budget for this system is 5-6 GB, not 8.

Estimated minimums per component: k3s control plane and containerd 500-700 MB; PostgreSQL 300-500 MB;
Elasticsearch 1 GB heap plus overhead, around 1.5 GB resident; the application 384-512 MB heap, around
700 MB resident; plus operating system and headroom for a full reindex.

Inside a 5-6 GB budget, the k3s control plane is the one line item that buys nothing here. On a single
node with a single deployment, Kubernetes provides declarativeness, probes, limits and secrets — all of
which docker compose also provides. Its real value in this project is as a demonstration of a skill the
market asks for (Kubernetes appears in 58% of vacancies in the market survey). That value does not
require paying 500-700 MB continuously.

## Decision

**Production runs on docker compose on the host:** application, PostgreSQL, Elasticsearch.

**k3s manifests live in the repository and are real, and CI proves it:** schema validation,
`kubectl --dry-run`, and an actual deploy onto a kind cluster inside GitHub Actions. They carry resource
requests and limits, liveness and readiness probes, and secrets that are not in the manifest. A reader
does not have to take their correctness on faith, and they are not paying for them in production RAM.

**Memory budget, assigned explicitly rather than left to defaults:**

| Component | Allocation |
|---|---|
| Elasticsearch | 1 GB heap, container limit ~1.75 GB |
| PostgreSQL | shared buffers 256 MB, container limit ~512 MB |
| Application | heap as a percentage of the container limit (~70-75%), container limit 768 MB |
| Reserved | ~1 GB headroom for reindexing and for the other applications on the box |

**JVM heap is a fraction of the container limit, not equal to it** — deliberately, because besides the
heap a JVM container holds metaspace, the code cache, thread stacks, direct buffers and GC structures.
If the heap equals the limit, the kernel kills the cgroup, and that failure looks nothing like an
`OutOfMemoryError`: no stack trace, no heap dump, just a sudden death. The distinction is documented in
the deployment section of the README because it is exactly the kind of thing that costs an evening in
production.

## Consequences

Positive:

- The system fits the real budget with headroom, and the numbers are written down rather than discovered
  under load.
- The Kubernetes artefacts are verifiable rather than decorative, which is the honest version of
  demonstrating that skill.
- Production has fewer moving parts to debug when something breaks at 23:00.

Negative, accepted:

- Two deployment descriptions exist (compose and manifests), and they can drift. CI validates the
  manifests but cannot prove they are equivalent to compose; the README states which one production uses.
- Without an orchestrator there is no rolling update, so a deploy is a short restart. At a once-daily
  scan and a single reader, acceptable — and ShedLock's overlap protection (ADR-0006) keeps its other
  justification, the manual run landing on a scheduled one.
- Elasticsearch remains the largest consumer. If the other applications on the box grow, the first lever
  is dropping its heap to 512 MB, and the second is ADR-0007's fallback position: the index can be
  rebuilt from Postgres at any time, so losing it is an inconvenience, not data loss.
