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

## Addendum, 2026-09-13: verified at the first build

The promise above — "verified at the first build rather than assumed here" — kept. Each line was checked
against Maven Central metadata and the project's own release notes or compatibility matrix, then
exercised by the skeleton build wherever the skeleton uses it. ShedLock is the one line not exercised
yet: it arrives with run orchestration.

| Component | Version used | Evidence of readiness for Boot 4.1 on Java 25 |
|---|---|---|
| Spring Boot | 4.1.1 | System requirements: Java 17 up to and including Java 26 |
| ShedLock | 7.10.1 | Compatibility matrix: the 7.x line targets Spring 7.0 and Spring Boot 4.x |
| Flyway | 12.4.0, managed by Boot (13.6.0 exists) | Boot's managed line is the tested pairing; the harvest migration runs on it under Java 25 |
| Testcontainers | 2.0.5, managed by Boot | The line Boot 4.1 itself is built against |
| Thymeleaf | 3.1.5, managed by Boot | The Spring integration artifact is still `thymeleaf-spring6` on Spring Framework 7 |
| Elasticsearch Java client | 9.4.5, managed by Boot (9.5.3 exists) | Requires Java 17 |
| ArchUnit | 1.5.0, as `archunit-junit6` | Java 25 class files since 1.4.1; a JUnit 6 module since 1.5.0 |
| Spotless | Maven plugin 3.10.2 | Handles `import module` declarations; formatter versions adjusted for JVM 25 |
| Checkstyle | 14.1.0 | Parses all Java 25 language features; needs a JRE of 21 or later |
| SpotBugs | 4.10.4, Maven plugin 4.10.4.1 | Built on ASM 9.10.1, which reads Java 25 class files |

Three details that are not decisions, but would each cost an afternoon to rediscover:

- Boot 4.1 brings JUnit Jupiter 6, so ArchUnit's JUnit 5 artifact is the wrong one: use `archunit-junit6`.
- Testcontainers 2 renamed every module — `org.testcontainers:postgresql` is now
  `org.testcontainers:testcontainers-postgresql` — and moved container classes to
  `org.testcontainers.<module>`. The old coordinates stop at 1.21.4 and are not managed by the 2.x BOM.
- `maven-checkstyle-plugin` 3.6.0 bundles an older Checkstyle that cannot parse Java 25, so the
  Checkstyle dependency is overridden explicitly.

Not verified yet, because nothing in the first build exercises it: **WireMock**. Its stable line is
3.13.x while 4.0 has been in beta for over a year, and no statement of JUnit Jupiter 6 support was found.
That check belongs to the first transport test. The fallback, if the JUnit extension does not work, is
driving `WireMockServer` directly.

## Addendum, 2026-09-29: WireMock, verified at the first transport test

The open question above is closed. `org.wiremock:wiremock-standalone` 3.13.2 is the test dependency, and
its JUnit extension, `WireMockExtension` registered with `@RegisterExtension`, works on JUnit Jupiter 6:
the transport tests run through it. The fallback of driving `WireMockServer` by hand was not needed.

The standalone artifact rather than `org.wiremock:wiremock` is deliberate: it shades the Jetty 11 that
WireMock 3 runs on. The plain artifact would take its Jetty version from Boot's dependency management,
which manages a newer line, and fail at runtime.

## Addendum, 2026-09-30: Jackson YAML reads the configuration files

`tools.jackson.dataformat:jackson-dataformat-yaml`, at the version Boot's Jackson BOM sets (3.1.5), reads the
configuration files into the records their owners define. Chosen for what a person editing a file needs: exact
kebab-case keys, an unknown key refused rather than ignored, and a failure that names the file, line, column and
the path of the entry at fault. It is also the library that writes the canonical JSON a rule set version is hashed
from (ADR-0008 addendum), so reading and hashing share one model.

Rejected: Spring Boot's YAML loader and `Binder`, already on the classpath. Relaxed binding accepts three
spellings of every key, map keys such as `c++` are mangled, and errors carry no line numbers.

Costs: a second YAML parser, snakeyaml-engine (YAML 1.2), beside the SnakeYAML Boot uses for `application.yaml`.
YAML 1.2 is itself a small gain here: `no` and `on` stay strings, so a country code `NO` is not a boolean.

## Addendum, 2026-10-01: jsoup, ShedLock exercised, zstd-jni

| Component | Version | Why, and the evidence |
|---|---|---|
| jsoup | 1.23.2 | HTML posting pages: schema.org microdata, JSON-LD in script elements, labelled pairs, descriptions to text. Pure Java; the latest release on Maven Central |
| ShedLock | 7.10.1 | Exercised now: one run at a time through the `harvest.shedlock` table, with the database's clock |
| zstd-jni | 1.5.7-20 | The archive compressed against a dictionary per host (ADR-0003 addendum of 2026-10-01). The JDK's `Deflater` has a 32 KB window, far smaller than a page template; measured ×89 against ×10 without a dictionary |

zstd-jni loads a native library, bundled for Windows and Linux. Java 25 permits that only with native access enabled,
and warns now and will refuse later without it, so the application and the test JVM run with
`--enable-native-access=ALL-UNNAMED`; the production image needs the same flag.

## Addendum, 2026-10-05: commonmark-java renders the report's HTML copy

| Component | Version | Why, and the evidence |
|---|---|---|
| commonmark-java, with its GFM tables extension | 0.30.0 | The report goes to Telegram as Markdown and as HTML (ADR-0016 addendum of 2026-10-05), and the HTML is the Markdown rendered, so the two cannot differ. A CommonMark parser with tables is not something to write by hand. Pure Java, no transitive dependencies; the latest release on Maven Central (August 2026) |

The report is Markdown with a few tags of its own — folded sections, anchors — and with titles and employer names as
boards wrote them. The renderer passes raw markup only when it is nothing but those tags; anything else, a `<script>` in a
posting's title included, is written as text, and a link that is not to a web page is dropped.

## Addendum, 2026-10-13: Thymeleaf waits for the web interface without warning

The Thymeleaf starter has been a dependency since the first build and has no template yet: the web interface is not
built. Its auto-configuration checks for `classpath:/templates/` and warned on every start that the directory is
missing, on a run with no web application as on any other.

`spring.thymeleaf.check-template-location` is `false` in `application.yaml`. The dependency stays, by the owner's
decision of 2026-10-13: the interface will use it, and removing and re-adding it would only move this note. The setting
goes when the first template arrives, since from then on a missing directory is worth a warning again.

## Addendum, 2026-11-11: the search engine in tests, and the first template

`org.testcontainers:testcontainers-elasticsearch`, test scope, version from the Testcontainers BOM Boot manages
(2.0.5). It starts the image `compose.yaml` runs, `elasticsearch:9.5.3`, once for the search tests, with a 512 MB
heap and security off. It is no part of the shared test context: `SearchEngine` starts it on first use and the tests
build `SearchIndex` and `VacancySearch` by hand around its client, so no other test starts an engine or needs one
(ADR-0012). The container adds about half a minute to the suite.

The production code uses the typed client Boot constructs (`ElasticsearchClient`, 9.4.5 as managed) and constructs
no client itself (ADR-0011 rule 4). Documents are written as maps and read back as `JsonData`, so nothing depends on
which JSON mapper Boot hands the client.

`spring.thymeleaf.check-template-location: false` is removed, as the addendum of 2026-10-13 said it would be when the
first template arrived: `templates/search.html`.
