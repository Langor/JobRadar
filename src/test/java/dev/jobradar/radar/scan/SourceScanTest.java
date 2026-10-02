package dev.jobradar.radar.scan;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okForContentType;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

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
