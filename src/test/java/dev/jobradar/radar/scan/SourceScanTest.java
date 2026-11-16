package dev.jobradar.radar.scan;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okForContentType;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.run.RunTrigger;
import dev.jobradar.harvest.run.Runs;
import dev.jobradar.radar.adapter.Adapters;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.Boards;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.RadarRows;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * One board through the whole pipeline of a run, against WireMock and the test Postgres: collected over HTTP, read
 * back from the archive, recorded, observed, interpreted, and closed with the adapter's verdict (ADR-0006).
 *
 * <p>Not transactional, because a fetch refuses to run inside a transaction. Every row this test leaves belongs to
 * its WireMock host and is removed after it.
 */
@DatabaseTest
class SourceScanTest {

    @RegisterExtension
    static final WireMockExtension SERVER = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().gzipDisabled(true))
            .build();

    @Autowired
    private SourceScan scan;

    @Autowired
    private Adapters adapters;

    @Autowired
    private Boards boards;

    @Autowired
    private Runs runs;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void collectsParsesRecordsAndInterpretsOneBoard() throws IOException {
        SERVER.stubFor(get(urlPathEqualTo("/v1/boards/example/jobs"))
                .willReturn(okForContentType("application/json", fixture("greenhouse/board.json"))));
        RadarRows.Registered registered =
                new RadarRows(jdbc).board(URI.create(SERVER.baseUrl() + "/v1/boards/example/jobs"), "greenhouse");
        Board board = boards.find(registered.board()).orElseThrow();

        SourceOutcome first = scan.scan(board, adapters.of(board).orElseThrow(), runs.start(RunTrigger.MANUAL));
        RunId secondRun = runs.start(RunTrigger.MANUAL);
        SourceOutcome second = scan.scan(board, adapters.of(board).orElseThrow(), secondRun);

        assertThat(first.outcome()).contains(AttemptOutcome.OK_FULL);
        assertThat(first.postings()).isEqualTo(3);
        assertThat(second.outcome()).contains(AttemptOutcome.OK_FULL);
        assertThat(count("SELECT count(*) FROM radar.posting WHERE board_id = :board", registered))
                .isEqualTo(3);
        assertThat(count("""
                        SELECT count(*) FROM radar.posting_content c JOIN radar.posting p ON p.id = c.posting_id
                        WHERE p.board_id = :board""", registered))
                .as("the same board read twice adds no content version")
                .isEqualTo(3);
        assertThat(count("""
                        SELECT count(*) FROM radar.observation o JOIN radar.posting p ON p.id = o.posting_id
                        WHERE p.board_id = :board""", registered)).isEqualTo(6);
        assertThat(count("""
                        SELECT count(*) FROM radar.presence_event e JOIN radar.posting p ON p.id = e.posting_id
                        WHERE p.board_id = :board AND e.kind = 'appeared'""", registered))
                .as("three postings appeared in the first read, and the second read changed nothing")
                .isEqualTo(3);
        assertThat(count("""
                        SELECT count(*) FROM radar.presence_event e JOIN radar.posting p ON p.id = e.posting_id
                        WHERE p.board_id = :board""", registered)).isEqualTo(3);
        assertThat(count("""
                        SELECT count(DISTINCT a.posting_content_id) FROM radar.attribute a
                        JOIN radar.posting_content c ON c.id = a.posting_content_id
                        JOIN radar.posting p ON p.id = c.posting_id
                        WHERE p.board_id = :board""", registered))
                .as("every content version is interpreted in the source's commit")
                .isEqualTo(3);
        String verdict = jdbc.sql("""
                        SELECT outcome || ' ' || completeness FROM harvest.fetch_attempt
                        WHERE run_id = :run AND source_id = :source""")
                .param("run", secondRun.value())
                .param("source", registered.source().value())
                .query(String.class)
                .single();
        assertThat(verdict).isEqualTo("ok_full complete");
    }

    @Test
    void aPostingTheBoardCountsAndDoesNotShowIsNeitherSeenNorMissing() {
        Tenant tenant = tenant();
        RadarRows.Registered registered = tenant.registered();
        Board board = tenant.board();
        String jobs = tenant.jobs();
        String kotlinPath = "/job/Bucharest/Kotlin-Developer_R1002";
        String java = "{\"title\":\"Java Developer\",\"externalPath\":\"/job/Bucharest/Java-Developer_R1001\"}";
        String kotlin = "{\"title\":\"Kotlin Developer\",\"externalPath\":\"" + kotlinPath + "\"}";

        SourceOutcome both = scanned(board, jobs, 2, java, kotlin);
        SourceOutcome hidden = scanned(board, jobs, 2, java, "{\"bulletFields\":[\"R1002\",\"Bucharest\"]}");

        assertThat(both.outcome()).contains(AttemptOutcome.OK_FULL);
        assertThat(hidden.outcome())
                .as("the hidden record names the one posting of the board it can be")
                .contains(AttemptOutcome.OK_FULL);
        assertThat(hidden.detail()).isEqualTo("complete; 1 posting(s) counted and not shown");
        assertThat(streakOf(registered, kotlinPath))
                .as("withheld, so not missing")
                .isZero();
        String observations = """
                SELECT count(*) FROM radar.observation o JOIN radar.posting p ON p.id = o.posting_id
                WHERE p.board_id = :board AND p.external_id LIKE '%R1002'""";
        assertThat(count(observations, registered))
                .as("and not seen either: only the first read observed it")
                .isEqualTo(1);

        SourceOutcome unknown = scanned(board, jobs, 2, java, "{\"bulletFields\":[\"R9999\"]}");

        assertThat(unknown.outcome())
                .as("a hidden record that fits no posting of the board could be any of them")
                .contains(AttemptOutcome.OK_PARTIAL);
        assertThat(unknown.detail()).isEqualTo("partial_truncated; 1 posting(s) counted and not shown");
        assertThat(streakOf(registered, kotlinPath)).isZero();
        assertThat(unknown.truncatedInARow()).isEqualTo(1);

        SourceOutcome again = scanned(board, jobs, 2, java, "{\"bulletFields\":[\"R9999\"]}");

        assertThat(again.truncatedInARow())
                .as("cut short twice running: the count the report's note is written from")
                .isEqualTo(2);
        assertThat(again.detail())
                .isEqualTo("partial_truncated in 2 runs in a row; 1 posting(s) counted and not shown");

        SourceOutcome gone = scanned(board, jobs, 1, java);

        assertThat(gone.outcome()).contains(AttemptOutcome.OK_FULL);
        assertThat(streakOf(registered, kotlinPath))
                .as("no longer counted by the board: its absence is evidence now")
                .isEqualTo(1);
    }

    @Test
    void aReplayReadsEveryAttemptAgainAndInterpretsEachPostingOnceAfterTheLast() {
        Tenant tenant = tenant();
        RadarRows.Registered registered = tenant.registered();
        Board board = tenant.board();
        String java = "{\"title\":\"Java Developer\",\"externalPath\":\"/job/Bucharest/Java-Developer_R1001\"}";
        String kotlin = "{\"title\":\"Kotlin Developer\",\"externalPath\":\"/job/Bucharest/Kotlin-Developer_R1002\"}";
        scanned(board, tenant.jobs(), 2, java, kotlin);
        scanned(board, tenant.jobs(), 1, java);
        String interpreted = """
                SELECT count(DISTINCT a.posting_content_id) FROM radar.attribute a
                JOIN radar.posting_content c ON c.id = a.posting_content_id
                JOIN radar.posting p ON p.id = c.posting_id
                WHERE p.board_id = :board""";
        assertThat(count(interpreted, registered)).isEqualTo(2);
        // As after a change of rules: nothing of the board is derived under the rules in force.
        jdbc.sql("""
                        DELETE FROM radar.attribute WHERE posting_content_id IN (
                            SELECT c.id FROM radar.posting_content c JOIN radar.posting p ON p.id = c.posting_id
                            WHERE p.board_id = :board)""").param("board", registered.board().value()).update();

        SourceOutcome replayed = scan.replay(board, adapters.of(board).orElseThrow());

        assertThat(replayed.detail())
                .startsWith("replayed 2 attempt(s) in ")
                .contains(", interpreted 2 posting(s) in ");
        assertThat(replayed.postings()).as("what the last listing showed").isEqualTo(1);
        assertThat(count(interpreted, registered))
                .as("the posting only the first listing showed is interpreted too")
                .isEqualTo(2);
        assertThat(count("""
                        SELECT count(*) FROM radar.posting_content c JOIN radar.posting p ON p.id = c.posting_id
                        WHERE p.board_id = :board""", registered))
                .as("read again by the same adapter, the archive says what it said")
                .isEqualTo(2);
    }

    @Test
    void namesAPageThatDescribesNoPostingAndCountsTheRunsItWasAskedFor() throws IOException {
        String sitemap = "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"
                + "<url><loc>" + SERVER.baseUrl() + "/jobs/java-developer</loc></url>"
                + "<url><loc>" + SERVER.baseUrl() + "/jobs/never-a-posting</loc></url></urlset>";
        SERVER.stubFor(get(urlPathEqualTo("/sitemap.xml")).willReturn(okForContentType("application/xml", sitemap)));
        SERVER.stubFor(get(urlPathEqualTo("/jobs/java-developer"))
                .willReturn(okForContentType("text/html", fixture("sitemap/json-ld-posting.html"))));
        SERVER.stubFor(get(urlPathEqualTo("/jobs/never-a-posting"))
                .willReturn(okForContentType("text/html", "<html><body>About our teams</body></html>")));
        RadarRows.Registered registered =
                new RadarRows(jdbc).board(URI.create(SERVER.baseUrl() + "/sitemap.xml"), "feedvendor");
        jdbc.sql("UPDATE radar.board SET extraction_kind = 'sitemap', provider = NULL, slug = NULL WHERE id = :board")
                .param("board", registered.board().value())
                .update();
        Board board = boards.find(registered.board()).orElseThrow();

        SourceOutcome first = scan.scan(board, adapters.of(board).orElseThrow(), runs.start(RunTrigger.MANUAL));
        scan.scan(board, adapters.of(board).orElseThrow(), runs.start(RunTrigger.MANUAL));
        SourceOutcome third = scan.scan(board, adapters.of(board).orElseThrow(), runs.start(RunTrigger.MANUAL));

        URI unread = URI.create(SERVER.baseUrl() + "/jobs/never-a-posting");
        assertThat(first.outcome()).contains(AttemptOutcome.OK_FULL);
        assertThat(first.unreadPages()).isEqualTo(1);
        assertThat(first.unread()).containsExactly(new SourceOutcome.Unread(unread, "the page carries no posting", 1));
        assertThat(third.unread())
                .as("asked for in each of three runs: the page that reads is not asked for again")
                .containsExactly(new SourceOutcome.Unread(unread, "the page carries no posting", 3));
        SERVER.verify(1, getRequestedFor(urlPathEqualTo("/jobs/java-developer")));
        SERVER.verify(3, getRequestedFor(urlPathEqualTo("/jobs/never-a-posting")));
    }

    @Test
    void aTooManyRequestsOnTheFirstSearchIsATransientErrorAndNoEvidence() {
        Tenant tenant = tenant();
        String javaPath = "/job/Bucharest/Java-Developer_R1001";
        scanned(
                tenant.board(),
                tenant.jobs(),
                1,
                "{\"title\":\"Java Developer\",\"externalPath\":\"" + javaPath + "\"}");
        SERVER.stubFor(post(urlPathEqualTo(tenant.jobs())).willReturn(tooManyRequests()));

        SourceOutcome refused =
                scan.scan(tenant.board(), adapters.of(tenant.board()).orElseThrow(), runs.start(RunTrigger.MANUAL));

        assertThat(refused.outcome()).contains(AttemptOutcome.TRANSIENT_ERROR);
        assertThat(streakOf(tenant.registered(), javaPath))
                .as("a host asking for less traffic says nothing of its postings")
                .isZero();
        assertThat(count("""
                        SELECT count(*) FROM radar.presence_event e JOIN radar.posting p ON p.id = e.posting_id
                        WHERE p.board_id = :board AND e.kind <> 'appeared'""", tenant.registered())).isZero();
    }

    @Test
    void aTooManyRequestsInTheMiddleOfTheSearchLeavesAPartialListing() {
        Tenant tenant = tenant();
        String page = "/job/Bucharest/Developer_R%d";
        String firstPage = IntStream.range(0, 20)
                .mapToObj(n -> record("Developer " + n, page.formatted(n)))
                .collect(Collectors.joining(","));
        String lastPath = page.formatted(20);
        stubPage(tenant.jobs(), 0, 21, firstPage);
        stubPage(tenant.jobs(), 20, 21, record("Developer 20", lastPath));
        SourceOutcome whole =
                scan.scan(tenant.board(), adapters.of(tenant.board()).orElseThrow(), runs.start(RunTrigger.MANUAL));
        SERVER.stubFor(post(urlPathEqualTo(tenant.jobs()))
                .withRequestBody(matchingJsonPath("$.offset", equalTo("20")))
                .willReturn(tooManyRequests()));

        SourceOutcome cut =
                scan.scan(tenant.board(), adapters.of(tenant.board()).orElseThrow(), runs.start(RunTrigger.MANUAL));

        assertThat(whole.outcome()).contains(AttemptOutcome.OK_FULL);
        assertThat(whole.postings()).isEqualTo(21);
        assertThat(cut.outcome()).contains(AttemptOutcome.OK_PARTIAL);
        assertThat(cut.detail()).startsWith("partial_truncated");
        assertThat(streakOf(tenant.registered(), lastPath))
                .as("on the page the host refused, so not missing")
                .isZero();
    }

    // Retry-After past the longest the fetcher waits out, so the refusal stands at once instead of being waited for.
    private static ResponseDefinitionBuilder tooManyRequests() {
        return aResponse().withStatus(429).withHeader("Retry-After", "3600");
    }

    private static String record(String title, String path) {
        return "{\"title\":\"" + title + "\",\"externalPath\":\"" + path + "\"}";
    }

    private void stubPage(String jobs, int offset, int total, String records) {
        String answer = "{\"total\":" + total + ",\"jobPostings\":[" + records + "],\"facets\":[]}";
        SERVER.stubFor(post(urlPathEqualTo(jobs))
                .withRequestBody(matchingJsonPath("$.offset", equalTo(String.valueOf(offset))))
                .willReturn(okForContentType("application/json", answer)));
    }

    private record Tenant(RadarRows.Registered registered, Board board, String jobs) {}

    // A board of an ATS tenant of its own, so a test's stubs and rows meet no other test's.
    private Tenant tenant() {
        String tenant = "tenant" + UUID.randomUUID().toString().replace("-", "");
        RadarRows.Registered registered = new RadarRows(jdbc).board(URI.create(SERVER.baseUrl()), "workday");
        jdbc.sql("UPDATE radar.board SET slug = :slug WHERE id = :board")
                .param("slug", tenant + "/careers")
                .param("board", registered.board().value())
                .update();
        return new Tenant(
                registered, boards.find(registered.board()).orElseThrow(), "/wday/cxs/" + tenant + "/careers/jobs");
    }

    private SourceOutcome scanned(Board board, String jobs, int total, String... records) {
        String answer = "{\"total\":" + total + ",\"jobPostings\":[" + String.join(",", records) + "],\"facets\":[]}";
        SERVER.stubFor(post(urlPathEqualTo(jobs)).willReturn(okForContentType("application/json", answer)));
        return scan.scan(board, adapters.of(board).orElseThrow(), runs.start(RunTrigger.MANUAL));
    }

    private int streakOf(RadarRows.Registered registered, String externalId) {
        return jdbc.sql("SELECT missing_streak FROM radar.posting WHERE board_id = :board AND external_id = :id")
                .param("board", registered.board().value())
                .param("id", externalId)
                .query(Integer.class)
                .single();
    }

    @AfterEach
    void forgetThisServer() {
        String boardsOfThisHost = """
                SELECT b.id FROM radar.board b JOIN harvest.source s ON s.id = b.harvest_source_id
                WHERE s.host = :host""";
        String postings = "SELECT id FROM radar.posting WHERE board_id IN (" + boardsOfThisHost + ")";
        String contents = "SELECT id FROM radar.posting_content WHERE posting_id IN (" + postings + ")";
        String sources = "SELECT id FROM harvest.source WHERE host = :host";
        String attempts = "SELECT id FROM harvest.fetch_attempt WHERE source_id IN (" + sources + ")";
        for (String statement : List.of(
                "DELETE FROM radar.score_term WHERE score_id IN (SELECT id FROM radar.score"
                        + " WHERE posting_content_id IN (" + contents + "))",
                "DELETE FROM radar.score WHERE posting_content_id IN (" + contents + ")",
                "DELETE FROM radar.skill_mention WHERE posting_content_id IN (" + contents + ")",
                "DELETE FROM radar.attribute WHERE posting_content_id IN (" + contents + ")",
                "DELETE FROM radar.posting_flag WHERE posting_id IN (" + postings + ")",
                "DELETE FROM radar.observation WHERE posting_id IN (" + postings + ")",
                "DELETE FROM radar.presence_event WHERE posting_id IN (" + postings + ")",
                "DELETE FROM radar.posting_content WHERE posting_id IN (" + postings + ")",
                "DELETE FROM radar.posting WHERE board_id IN (" + boardsOfThisHost + ")",
                "DELETE FROM radar.board WHERE id IN (" + boardsOfThisHost + ")",
                "DELETE FROM harvest.fetch_page WHERE fetch_attempt_id IN (" + attempts + ")",
                "DELETE FROM harvest.fetch_attempt WHERE source_id IN (" + sources + ")",
                "DELETE FROM harvest.robots_cache WHERE host = :host",
                "DELETE FROM harvest.source WHERE host = :host")) {
            jdbc.sql(statement).param("host", "localhost:" + SERVER.getPort()).update();
        }
    }

    private int count(String sql, RadarRows.Registered registered) {
        return jdbc.sql(sql)
                .param("board", registered.board().value())
                .query(Integer.class)
                .single();
    }

    private static String fixture(String path) throws IOException {
        try (InputStream in = SourceScanTest.class.getResourceAsStream("/fixtures/" + path)) {
            return new String(in.readAllBytes(), UTF_8);
        }
    }
}
