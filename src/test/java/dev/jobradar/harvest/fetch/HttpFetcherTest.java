package dev.jobradar.harvest.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.archive.StoredSnapshot;
import dev.jobradar.harvest.fetch.FetchResult.Archived;
import dev.jobradar.harvest.fetch.FetchResult.BlockedByRobots;
import dev.jobradar.harvest.fetch.FetchResult.Failed;
import dev.jobradar.harvest.fetch.FetchResult.NotFound;
import dev.jobradar.harvest.fetch.FetchResult.NotModified;
import dev.jobradar.harvest.fetch.FetchResult.RobotsUnreadable;
import dev.jobradar.harvest.fetch.FetchResult.Skipped;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.harvest.source.SourceRegistry;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.HarvestRows;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The fetch path end to end, against WireMock and the test Postgres (ADR-0012): robots.txt, host limits,
 * retries, redirects, conditional requests, and what each case leaves in the archive and the attempt.
 *
 * <p>Not transactional, because a fetch refuses to run inside a transaction: its intake commits on its own.
 * Every row these tests leave is tied to this class's WireMock hosts and is removed after each test.
 */
@DatabaseTest
class HttpFetcherTest {

    @RegisterExtension
    static final WireMockExtension SERVER = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().gzipDisabled(true))
            .build();

    private static final String LISTING = "{\"jobs\":[{\"id\":1,\"title\":\"Senior Java Developer\"}]}";

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ExchangeLog log;

    @Autowired
    private Intake intake;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SourceRegistry sources;

    @Autowired
    private SnapshotStore snapshots;

    private HarvestRows rows;
    private FetcherHarness harness;
    private SourceId source;
    private FetchContext context;

    @BeforeEach
    void harvest() {
        rows = new HarvestRows(jdbc);
        harness = harness(3);
        source = rows.source(URI.create(SERVER.baseUrl()));
        context = new FetchContext(source, rows.run());
    }

    @AfterEach
    void forgetThisServer() {
        harness.clients.close();
        List<String> hosts = List.of("localhost:" + SERVER.getPort(), "127.0.0.1:" + SERVER.getPort());
        String sourcesOfTheseHosts = "SELECT id FROM harvest.source WHERE host IN (:hosts)";
        String attemptsOfTheseHosts =
                "SELECT id FROM harvest.fetch_attempt WHERE source_id IN (" + sourcesOfTheseHosts + ")";
        for (String statement : List.of(
                "DELETE FROM harvest.fetch_page WHERE fetch_attempt_id IN (" + attemptsOfTheseHosts + ")",
                "DELETE FROM harvest.fetch_attempt WHERE source_id IN (" + sourcesOfTheseHosts + ")",
                "DELETE FROM harvest.source WHERE host IN (:hosts)",
                "DELETE FROM harvest.robots_cache WHERE host IN (:hosts)")) {
            jdbc.sql(statement).param("hosts", hosts).update();
        }
    }

    @Test
    void aFetchInsideATransactionIsRefused() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withBody(LISTING)));

        // An interpretation transaction wrapped around a fetch would take the archive down with a failed parse.
        assertThatIllegalStateException()
                .isThrownBy(() -> transactions.executeWithoutResult(status -> fetch("/jobs")))
                .withMessageContaining("outside any database transaction");
        SERVER.verify(exactly(0), getRequestedFor(urlEqualTo("/jobs")));
    }

    @Test
    void theEarlierPagesOfAListingThatFailsPartWayStayArchived() {
        SERVER.stubFor(get("/jobs?page=1").willReturn(aResponse().withBody(LISTING)));
        SERVER.stubFor(get("/jobs?page=2").willReturn(aResponse().withStatus(503)));

        fetch("/jobs?page=1");
        FetchResult second = harness.fetcher.fetch(FetchSettings.get(url("/jobs?page=2"), false), context);

        // The adapter judges the attempt truncated; the page it has is already committed for it to parse.
        assertThat(second).isInstanceOf(Failed.class);
        assertThat(pages()).extracting(PageRow::status).containsExactly(200, 503);
        assertThat(attempt().errorKind()).isEqualTo("server_error");
    }

    @Test
    void archivesASuccessfulResponseAndRecordsTheExchange() {
        // Unique, because a snapshot keeps the content type of the first response that carried its body.
        String listing = "{\"jobs\":[\"" + UUID.randomUUID() + "\"]}";
        SERVER.stubFor(get("/jobs")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json; charset=utf-8")
                        .withHeader("ETag", "\"v1\"")
                        .withBody(listing)));

        FetchResult result = fetch("/jobs");

        assertThat(result).isInstanceOfSatisfying(Archived.class, archived -> {
            assertThat(archived.httpStatus()).isEqualTo(200);
            assertThat(archived.validators().etag()).contains("\"v1\"");
            StoredSnapshot stored = snapshots.read(archived.snapshot());
            assertThat(stored.body()).asString(UTF_8).isEqualTo(listing);
            assertThat(stored.contentType()).contains("application/json");
            assertThat(stored.declaredCharset()).contains("utf-8");
            assertThat(pages())
                    .containsExactly(new PageRow(0, 200, archived.snapshot().value(), "GET", url("/jobs")));
        });
        assertThat(attempt().errorKind()).isNull();
        assertThat(attempt().durationMs()).isNotNull();
    }

    @Test
    void archivesThePostBodyWithItsPage() {
        byte[] query = "{\"appliedFacets\":{},\"limit\":20,\"offset\":0}".getBytes(UTF_8);
        SERVER.stubFor(post("/api/jobs").willReturn(aResponse().withBody(LISTING)));

        harness.fetcher.fetch(
                new FetchRequest(
                        HttpMethod.POST,
                        URI.create(url("/api/jobs")),
                        Map.of("Content-Type", "application/json"),
                        query,
                        FetchSettings.QUICK,
                        ConditionalValidators.none(),
                        true),
                context);

        // A page queried by POST cannot be replayed without the body that produced it (ADR-0022).
        String sql = """
                SELECT p.request_body
                FROM harvest.fetch_page p JOIN harvest.fetch_attempt a ON a.id = p.fetch_attempt_id
                WHERE a.run_id = :run AND a.source_id = :source""";
        assertThat(jdbc.sql(sql)
                        .param("run", context.run().value())
                        .param("source", source.value())
                        .query(byte[].class)
                        .list())
                .containsExactly(query);
    }

    @Test
    void identicalBodiesFromTwoSourcesShareOneSnapshot() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withBody(LISTING)));
        SourceId mirror = rows.source(URI.create(SERVER.baseUrl()));

        FetchResult first = fetch("/jobs");
        FetchResult second =
                harness.fetcher.fetch(FetchSettings.get(url("/jobs")), new FetchContext(mirror, context.run()));

        assertThat(((Archived) second).snapshot()).isEqualTo(((Archived) first).snapshot());
    }

    @Test
    void aNotModifiedAnswerPointsAtTheArchivedSnapshot() {
        SERVER.stubFor(
                get("/jobs").willReturn(aResponse().withHeader("ETag", "\"v1\"").withBody(LISTING)));
        SERVER.stubFor(get("/jobs")
                .atPriority(1)
                .withHeader("If-None-Match", equalTo("\"v1\""))
                .willReturn(aResponse().withStatus(304)));
        Archived first = (Archived) fetch("/jobs");

        ConditionalValidators validators =
                harness.log.validatorsFor(source, HttpMethod.GET, URI.create(url("/jobs")), new byte[0]);
        FetchContext nextRun = new FetchContext(source, rows.run());
        FetchResult second = harness.fetcher.fetch(conditional("/jobs", validators), nextRun);

        assertThat(validators.etag()).contains("\"v1\"");
        assertThat(second).isEqualTo(new NotModified(first.snapshot()));
        assertThat(pagesOf(nextRun))
                .containsExactly(new PageRow(0, 304, first.snapshot().value(), "GET", url("/jobs")));
    }

    @Test
    void refusesValidatorsForARequestWithNoArchivedResponse() {
        FetchRequest request = conditional("/jobs", new ConditionalValidators(Optional.of("\"v1\""), Optional.empty()));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> harness.fetcher.fetch(request, context))
                .withMessageContaining("no archived response");
    }

    @Test
    void retriesATransientServerError() {
        SERVER.stubFor(get("/jobs")
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("failed once"));
        SERVER.stubFor(get("/jobs")
                .inScenario("flaky")
                .whenScenarioStateIs("failed once")
                .willReturn(aResponse().withStatus(502))
                .willSetStateTo("failed twice"));
        SERVER.stubFor(get("/jobs")
                .inScenario("flaky")
                .whenScenarioStateIs("failed twice")
                .willReturn(aResponse().withBody(LISTING)));

        FetchResult result = fetch("/jobs");

        assertThat(result).isInstanceOf(Archived.class);
        SERVER.verify(exactly(3), getRequestedFor(urlEqualTo("/jobs")));
        // Only the exchange that stands as the answer is a page.
        assertThat(pages()).extracting(PageRow::status).containsExactly(200);
    }

    @Test
    void doesNotRepeatARequestTheSourceDidNotDeclareSafe() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withStatus(503)));

        FetchResult result = harness.fetcher.fetch(FetchSettings.get(url("/jobs"), false), context);

        assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> {
            assertThat(failed.kind()).isEqualTo(FetchErrorKind.SERVER_ERROR);
            assertThat(failed.httpStatus()).hasValue(503);
        });
        SERVER.verify(exactly(1), getRequestedFor(urlEqualTo("/jobs")));
        assertThat(pages()).extracting(PageRow::status).containsExactly(503);
        assertThat(attempt())
                .isEqualTo(new AttemptRow(
                        "server_error", 503, "HTTP 503", attempt().durationMs()));
    }

    @Test
    void neverRepeatsANotFound() {
        SERVER.stubFor(get("/jobs/1").willReturn(aResponse().withStatus(404)));

        FetchResult result = fetch("/jobs/1");

        assertThat(result).isEqualTo(new NotFound(404));
        SERVER.verify(exactly(1), getRequestedFor(urlEqualTo("/jobs/1")));
        assertThat(pages()).extracting(PageRow::status).containsExactly(404);
    }

    @Test
    void waitsOutAShortRetryAfterForTheWholeHost() {
        SERVER.stubFor(get("/jobs")
                .inScenario("busy")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "2"))
                .willSetStateTo("rested"));
        SERVER.stubFor(get("/jobs")
                .inScenario("busy")
                .whenScenarioStateIs("rested")
                .willReturn(aResponse().withBody(LISTING)));

        FetchResult result = fetch("/jobs");

        assertThat(result).isInstanceOf(Archived.class);
        assertThat(harness.sleeper.waits()).contains(Duration.ofSeconds(2));
    }

    @Test
    void holdsTheWholeHostBackOnATooManyRequestsThatNamesNoPause() {
        SERVER.stubFor(get("/jobs")
                .inScenario("busy")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429))
                .willSetStateTo("rested"));
        SERVER.stubFor(get("/jobs")
                .inScenario("busy")
                .whenScenarioStateIs("rested")
                .willReturn(aResponse().withBody(LISTING)));

        FetchResult result = fetch("/jobs");

        // A 429 asks for less traffic: repeating it after the retry's own seconds would be barely slower.
        assertThat(result).isInstanceOf(Archived.class);
        assertThat(harness.sleeper.waits()).contains(FetchSettings.RATE_LIMITED_PAUSE);
    }

    @Test
    void aServerErrorIsRepeatedWithoutHoldingTheHostBack() {
        SERVER.stubFor(get("/jobs")
                .inScenario("down")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("up"));
        SERVER.stubFor(get("/jobs")
                .inScenario("down")
                .whenScenarioStateIs("up")
                .willReturn(aResponse().withBody(LISTING)));

        FetchResult result = fetch("/jobs");

        assertThat(result).isInstanceOf(Archived.class);
        assertThat(harness.sleeper.waits()).doesNotContain(FetchSettings.RATE_LIMITED_PAUSE);
    }

    @Test
    void doesNotWaitOutARetryAfterLongerThanTheLongestAllowed() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));

        FetchResult result = fetch("/jobs");

        assertThat(result)
                .isInstanceOfSatisfying(
                        Failed.class, failed -> assertThat(failed.kind()).isEqualTo(FetchErrorKind.RATE_LIMITED));
        SERVER.verify(exactly(1), getRequestedFor(urlEqualTo("/jobs")));
    }

    @Test
    void doesNotRequestWhatRobotsTxtDisallows() {
        SERVER.stubFor(get("/robots.txt").willReturn(aResponse().withBody("User-agent: *\nDisallow: /private\n")));

        FetchResult result = fetch("/private/jobs");

        assertThat(result).isInstanceOf(BlockedByRobots.class);
        SERVER.verify(exactly(0), getRequestedFor(urlEqualTo("/private/jobs")));
        assertThat(robotsStateOf(source)).isEqualTo("blocked");
    }

    @Test
    void readsRobotsTxtOncePerHost() {
        SERVER.stubFor(get("/robots.txt").willReturn(aResponse().withBody("User-agent: *\nDisallow: /private\n")));
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withBody(LISTING)));

        fetch("/jobs");
        fetch("/jobs");

        SERVER.verify(exactly(1), getRequestedFor(urlEqualTo("/robots.txt")));
        assertThat(robotsStateOf(source)).isEqualTo("allowed");
    }

    @Test
    void aHostWhoseRobotsTxtCannotBeReadIsNotFetchedNorCalledBlocked() {
        SERVER.stubFor(get("/robots.txt").willReturn(aResponse().withStatus(503)));
        String before = robotsStateOf(source);

        FetchResult result = fetch("/jobs");

        // RFC 9309 disallows everything, but that is a failure to learn the host's policy, not its policy.
        assertThat(result).isInstanceOf(RobotsUnreadable.class);
        SERVER.verify(exactly(0), getRequestedFor(urlEqualTo("/jobs")));
        assertThat(robotsStateOf(source)).isEqualTo(before);
    }

    @Test
    void honoursTheCrawlDelayOfRobotsTxt() {
        SERVER.stubFor(get("/robots.txt").willReturn(aResponse().withBody("User-agent: *\nCrawl-delay: 5\n")));
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withBody(LISTING)));

        fetch("/jobs");
        fetch("/jobs");

        assertThat(harness.sleeper.waits()).contains(Duration.ofSeconds(5));
    }

    @Test
    void aHostSharedBySourcesIsTreatedAsTheStrictestAsks() {
        rows.source(URI.create(SERVER.baseUrl() + "/careers"), Duration.ofSeconds(3), 1);
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withBody(LISTING)));

        fetch("/jobs");
        fetch("/jobs");

        // robots.txt is a request to the host too: it starts at once, and each request after it waits 3 s more.
        assertThat(harness.sleeper.waits()).containsExactly(Duration.ofSeconds(3), Duration.ofSeconds(6));
    }

    @Test
    void followsARedirectAndRecordsEachHop() {
        SERVER.stubFor(get("/old").willReturn(aResponse().withStatus(301).withHeader("Location", "/new")));
        SERVER.stubFor(get("/new").willReturn(aResponse().withBody(LISTING)));

        FetchResult result = fetch("/old");

        assertThat(result)
                .isInstanceOfSatisfying(
                        Archived.class,
                        archived -> assertThat(pages())
                                .containsExactly(
                                        new PageRow(0, 301, null, "GET", url("/old")),
                                        new PageRow(1, 200, archived.snapshot().value(), "GET", url("/new"))));
    }

    @Test
    void followsARedirectWhoseAddressIsWrittenWithSpaces() {
        // A careers site answers an address that held an encoded plus sign with a Location of raw spaces.
        SERVER.stubFor(get("/job/C%2B%2B-Developer/1372794457/")
                .willReturn(aResponse().withStatus(302).withHeader("Location", "/job/C  -Developer/305463-en_US/")));
        SERVER.stubFor(get("/job/C%20%20-Developer/305463-en_US/")
                .willReturn(aResponse().withBody(LISTING)));

        FetchResult result = fetch("/job/C%2B%2B-Developer/1372794457/");

        assertThat(result)
                .isInstanceOfSatisfying(
                        Archived.class,
                        archived -> assertThat(pages())
                                .containsExactly(
                                        new PageRow(0, 302, null, "GET", url("/job/C%2B%2B-Developer/1372794457/")),
                                        new PageRow(
                                                1,
                                                200,
                                                archived.snapshot().value(),
                                                "GET",
                                                url("/job/C%20%20-Developer/305463-en_US/"))));
    }

    @Test
    void aRedirectToNoAddressFailsTheRequest() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withStatus(302).withHeader("Location", "http://[nowhere")));

        FetchResult result = fetch("/jobs");

        assertThat(result)
                .isInstanceOfSatisfying(
                        Failed.class,
                        failed -> assertThat(failed.detail()).isEqualTo("A redirect to an unusable address"));
    }

    @Test
    void aRedirectIntoADisallowedPathIsNotFollowed() {
        SERVER.stubFor(get("/robots.txt").willReturn(aResponse().withBody("User-agent: *\nDisallow: /private\n")));
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withStatus(302).withHeader("Location", "/private/jobs")));

        FetchResult result = fetch("/jobs");

        assertThat(result).isInstanceOf(BlockedByRobots.class);
        SERVER.verify(exactly(0), getRequestedFor(urlEqualTo("/private/jobs")));
    }

    @Test
    void aRedirectToAnotherHostAsksThatHostsRobotsTxt() {
        String otherHost = "http://127.0.0.1:" + SERVER.getPort();
        SERVER.stubFor(get("/robots.txt")
                .withHost(equalTo("127.0.0.1"))
                .willReturn(aResponse().withBody("User-agent: *\nDisallow: /\n")));
        SERVER.stubFor(
                get("/start").willReturn(aResponse().withStatus(302).withHeader("Location", otherHost + "/jobs")));

        FetchResult result = fetch("/start");

        assertThat(result).isInstanceOf(BlockedByRobots.class);
        SERVER.verify(exactly(2), getRequestedFor(urlEqualTo("/robots.txt")));
        SERVER.verify(exactly(0), getRequestedFor(urlEqualTo("/jobs")));
    }

    @Test
    void aRedirectOfAPostIsNotFollowed() {
        SERVER.stubFor(post("/search").willReturn(aResponse().withStatus(303).withHeader("Location", "/results")));

        FetchResult result = harness.fetcher.fetch(
                new FetchRequest(
                        HttpMethod.POST,
                        URI.create(url("/search")),
                        Map.of(),
                        "{}".getBytes(UTF_8),
                        FetchSettings.QUICK,
                        ConditionalValidators.none(),
                        true),
                context);

        assertThat(result).isInstanceOfSatisfying(Failed.class, failed -> {
            assertThat(failed.kind()).isEqualTo(FetchErrorKind.CLIENT_ERROR);
            assertThat(failed.detail()).contains("POST");
        });
        SERVER.verify(exactly(0), getRequestedFor(urlEqualTo("/results")));
    }

    @Test
    void aRedirectLoopEndsAtTheLimit() {
        SERVER.stubFor(get("/loop").willReturn(aResponse().withStatus(302).withHeader("Location", "/loop")));

        FetchResult result = fetch("/loop");

        assertThat(result)
                .isInstanceOfSatisfying(
                        Failed.class, failed -> assertThat(failed.detail()).isEqualTo("More than 5 redirects"));
        SERVER.verify(exactly(6), getRequestedFor(urlEqualTo("/loop")));
    }

    @Test
    void anOversizedBodyFailsTheAttemptAndLeavesNoPage() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withBody("x".repeat(5_000))));

        FetchResult result = fetch("/jobs");

        assertThat(result)
                .isInstanceOfSatisfying(
                        Failed.class, failed -> assertThat(failed.kind()).isEqualTo(FetchErrorKind.BODY_TOO_LARGE));
        assertThat(pages()).isEmpty();
        assertThat(attempt().errorKind()).isEqualTo("body_too_large");
        assertThat(attempt().httpStatus()).isEqualTo(200);
    }

    @Test
    void aConnectionThatBreaksIsRecordedOnTheAttempt() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        FetchResult result = harness.fetcher.fetch(FetchSettings.get(url("/jobs"), false), context);

        assertThat(result)
                .isInstanceOfSatisfying(
                        Failed.class, failed -> assertThat(failed.kind()).isEqualTo(FetchErrorKind.CONNECTION_FAILED));
        assertThat(pages()).isEmpty();
        assertThat(attempt().errorKind()).isEqualTo("connection_failed");
        assertThat(attempt().httpStatus()).isNull();
    }

    @Test
    void aHostThatKeepsFailingIsSkippedForTheRestOfTheRun() {
        harness.clients.close();
        harness = harness(1);
        SERVER.stubFor(get("/a").willReturn(aResponse().withStatus(503)));
        SERVER.stubFor(get("/b").willReturn(aResponse().withBody(LISTING)));
        SourceId neighbour = rows.source(URI.create(SERVER.baseUrl() + "/b"));

        harness.fetcher.fetch(FetchSettings.get(url("/a"), false), context);
        FetchResult result =
                harness.fetcher.fetch(FetchSettings.get(url("/b")), new FetchContext(neighbour, context.run()));

        assertThat(result).isInstanceOf(Skipped.class);
        SERVER.verify(exactly(0), getRequestedFor(urlEqualTo("/b")));
    }

    private FetcherHarness harness(int hostFailureThreshold) {
        return new FetcherHarness(jdbc, sources, log, intake, hostFailureThreshold);
    }

    private FetchResult fetch(String path) {
        return harness.fetcher.fetch(FetchSettings.get(url(path)), context);
    }

    private static FetchRequest conditional(String path, ConditionalValidators validators) {
        return new FetchRequest(
                HttpMethod.GET, URI.create(url(path)), Map.of(), new byte[0], FetchSettings.QUICK, validators, true);
    }

    private static String url(String path) {
        return SERVER.baseUrl() + path;
    }

    record PageRow(int pageNo, int status, Long snapshot, String method, String url) {}

    record AttemptRow(String errorKind, Integer httpStatus, String errorMessage, Long durationMs) {}

    private List<PageRow> pages() {
        return pagesOf(context);
    }

    private List<PageRow> pagesOf(FetchContext attemptContext) {
        String sql = """
                SELECT p.page_no, p.http_status, p.snapshot_id, p.method, p.url
                FROM harvest.fetch_page p JOIN harvest.fetch_attempt a ON a.id = p.fetch_attempt_id
                WHERE a.run_id = :run AND a.source_id = :source
                ORDER BY p.page_no""";
        return jdbc.sql(sql)
                .param("run", attemptContext.run().value())
                .param("source", attemptContext.source().value())
                .query((row, n) -> new PageRow(
                        row.getInt("page_no"),
                        row.getInt("http_status"),
                        row.getObject("snapshot_id", Long.class),
                        row.getString("method"),
                        row.getString("url")))
                .list();
    }

    private AttemptRow attempt() {
        String sql = """
                SELECT error_kind, http_status, error_message, duration_ms FROM harvest.fetch_attempt
                WHERE run_id = :run AND source_id = :source""";
        return jdbc.sql(sql)
                .param("run", context.run().value())
                .param("source", context.source().value())
                .query((row, n) -> new AttemptRow(
                        row.getString("error_kind"),
                        row.getObject("http_status", Integer.class),
                        row.getString("error_message"),
                        row.getObject("duration_ms", Long.class)))
                .single();
    }

    private String robotsStateOf(SourceId id) {
        return jdbc.sql("SELECT robots_state FROM harvest.source WHERE id = :id")
                .param("id", id.value())
                .query(String.class)
                .single();
    }
}
