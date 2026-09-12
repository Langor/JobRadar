# ADR-0019. Spring Boot 4.1 on Java 25, Elasticsearch 9 client, and no resilience library

- Status: accepted
- Date: 2026-09-12
- Decision made: deliberately, replacing the requirement's "Spring Boot 3.x + Resilience4j"
- Follows: ADR-0005, ADR-0013, ADR-0014

## Context

The original requirements named Spring Boot 3.x, Elasticsearch 8.x and Resilience4j (circuit breaker,
bulkhead, rate limiter per source).

Two facts changed the analysis.

**Spring Boot 3.5 left open-source support on 30 June 2026**, with 3.5.16 as the final OSS patch; 4.1 is
current as of August 2026, and Java 25 is first-class there. A public repository started in September
2026 on a line that receives no security patches is the first thing an attentive reader notices, and
there is no good explanation for it.

**Spring Framework 7 ships core resilience features** — `@Retryable`, `@ConcurrencyLimit`,
`RetryTemplate`, enabled by `@EnableResilientMethods`. Circuit breaking is not among them, which is
precisely the part this project does not need in library form.

## Decision

Spring Boot 4.1 on Java 25, Maven, PostgreSQL with Flyway, Elasticsearch 9.x through the official Java
client. **No resilience library.**

| Mechanism | How it is provided | Why not a library |
|---|---|---|
| Retries with backoff and jitter | `@Retryable` / `RetryTemplate` from Spring Framework 7 | Already in the platform |
| Per-host concurrency limit | A semaphore per host, written here | `@ConcurrencyLimit` throttles a method, not a key. The limit has to be per host, i.e. keyed by an argument value — neither the built-in annotation nor Resilience4j does that without a wrapper. Ten lines of explicit code are more honest than configuration that does something adjacent |
| Host failure inside a run | Own counter: after N failures for a host, its remaining boards are skipped with outcome `SKIPPED` | A sliding window over one to three requests per source per day never reaches the minimum call count, so a configured breaker would never open. The real failure domain is the host, and within a run a counter is the whole mechanism |
| Degradation across runs | Board health in Postgres (ADR-0005, ADR-0014) | Library state lives in memory and is lost on restart, while "this board is broken" must be remembered for days |

Elasticsearch 9.x rather than 8.19: the client API differs little between the lines, and 8.19 is the
final minor of a departing one.

## Consequences

Positive:

- Every resilience mechanism in the system is a few lines that can be read, tested (ADR-0012) and
  explained, instead of configuration whose behaviour at this call volume would be inert.
- One fewer dependency to justify, and the README gains a paragraph on when Resilience4j *would* be
  warranted — the same reasoning already applied to the absence of a message broker and of a plugin
  framework. Three instances of the same judgement pattern are a stronger signal than three libraries.
- Security patches keep arriving for the platform.

Negative, accepted:

- Hand-written per-host limiting and host failure counting are code this project now owns and must test.
  Both are small and both are exercised by the transport tests.
- Boot 4 is newer than some of the ecosystem. ShedLock, Flyway, Testcontainers and Thymeleaf with HTMX
  are expected to be fine, and the Elasticsearch client is independent of Boot, but this is verified at
  the first build rather than assumed here. If something is genuinely not ready, that is its own
  decision — not a reason to return to an end-of-life line.
