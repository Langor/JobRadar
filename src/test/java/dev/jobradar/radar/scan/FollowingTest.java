package dev.jobradar.radar.scan;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okForContentType;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.fetch.FetchContext;
import dev.jobradar.harvest.run.FetchAttempts;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.SourceRegistry;
import dev.jobradar.radar.adapter.Fetched;
import dev.jobradar.radar.adapter.PostingPages;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import dev.jobradar.radar.presence.Presence;
import dev.jobradar.radar.report.Findings;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.RadarRows;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Copies followed to their own pages, against WireMock and the test Postgres (ADR-0026): a page with markup describes
 * its copy, a page that is gone ends its copy, and the host is read as a source of its own.
 *
 * <p>Not transactional, because a fetch refuses to run inside a transaction. Every row this test leaves belongs to its
 * hosts and is removed after it.
 */
@DatabaseTest
class FollowingTest {

    @RegisterExtension
    static final WireMockExtension EMPLOYER = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().gzipDisabled(true))
            .build();

    private final String aggregator = "aggregator-" + UUID.randomUUID() + ".example.org";

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Postings postings;

    @Autowired
    private Presence presence;

    @Autowired
    private PostingPages pages;

    @Autowired
    private SourceRegistry sources;

    @Autowired
    private FetchAttempts attempts;

    @Autowired
    private FollowedHost hosts;

    @Autowired
    private RulesInForce rules;

    @Autowired
    private SnapshotStore snapshots;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private Clock clock;

    @Test
    void describesACopyFromItsPageAndEndsOneWhosePageIsGone() throws IOException {
        EMPLOYER.stubFor(get(urlPathEqualTo("/jobs/42"))
                .willReturn(okForContentType("text/html; charset=utf-8", fixture("pages/ing-posting.html"))));
        EMPLOYER.stubFor(get(urlPathEqualTo("/jobs/43")).willReturn(notFound()));
        RadarRows rows = new RadarRows(jdbc);
        BoardId board = rows.board(URI.create("https://" + aggregator + "/api/search"), "feedvendor")
                .board();
        jdbc.sql("UPDATE radar.board SET declares_complete = false WHERE id = :id")
                .param("id", board.value())
                .update();
        RunId run = rows.run();
        PostingId described = copy(board, run, "42", "Senior Java Developer @ING Hubs Romania");
        PostingId closed = copy(board, run, "43", "Java Developer");
        Following following = following(List.of(described, closed));

        FollowedHost.Tally tally = following.follow(run);

        assertThat(tally).isEqualTo(new FollowedHost.Tally(2, 1, 1, 0, List.of()));
        PostingDraft latest = postings.latestDraft(described).orElseThrow().draft();
        assertThat(latest.title()).as("the board's title stays").isEqualTo("Senior Java Developer @ING Hubs Romania");
        assertThat(latest.description()).isPresent();
        assertThat(latest.employer()).contains("ING Hubs");
        assertThat(latest.published()).isPresent();
        assertThat(column("SELECT stated_identifier FROM radar.posting WHERE id = :id", described))
                .isEqualTo("REQ-10117860");
        assertThat(column("SELECT presence_state FROM radar.posting WHERE id = :id", closed))
                .isEqualTo("gone");
        assertThat(column("SELECT presence_state FROM radar.posting WHERE id = :id", described))
                .isEqualTo("active");
        String host = Host.of(URI.create(EMPLOYER.baseUrl())).name();
        assertThat(jdbc.sql("""
                        SELECT s.origin || ' ' || a.outcome || ' ' || a.completeness
                        FROM harvest.fetch_attempt a JOIN harvest.source s ON s.id = a.source_id
                        WHERE s.key = :key AND a.run_id = :run""")
                        .param("key", SourceRegistry.FOLLOWED + host)
                        .param("run", run.value())
                        .query(String.class)
                        .single())
                .as("the employer's host is read as a source of its own")
                .isEqualTo("followed ok_partial partial_structural");
        String interpreted = """
                SELECT count(DISTINCT a.posting_content_id)::text FROM radar.attribute a
                JOIN radar.posting_content c ON c.id = a.posting_content_id WHERE c.posting_id = :id""";
        assertThat(column(interpreted, described))
                .as("what the page described is interpreted in the host's commit")
                .isEqualTo("1");

        FollowedHost.Tally again = following.follow(rows.run());

        assertThat(again).as("a page checked is left alone for the interval").isEqualTo(FollowedHost.Tally.NONE);
    }

    @Test
    void aDefectOnOneHostIsThatHostsOutcomeAndTheOthersAreRead() throws IOException {
        EMPLOYER.stubFor(get(urlPathEqualTo("/jobs/42"))
                .willReturn(okForContentType("text/html; charset=utf-8", fixture("pages/ing-posting.html"))));
        // WireMock serves one server under two host names, which following reads as two hosts.
        String elsewhere = EMPLOYER.baseUrl().replace("localhost", "127.0.0.1");
        RadarRows rows = new RadarRows(jdbc);
        BoardId board = rows.board(URI.create("https://" + aggregator + "/api/search"), "feedvendor")
                .board();
        jdbc.sql("UPDATE radar.board SET declares_complete = false WHERE id = :id")
                .param("id", board.value())
                .update();
        RunId run = rows.run();
        PostingId described = copy(board, run, "42", "Senior Java Developer @ING Hubs Romania");
        PostingId unread = copy(board, run, elsewhere, "43", "Java Developer");
        PostingPages defective = new PostingPages(null, null, null) {
            @Override
            public Fetched request(URI page, FetchContext context) {
                if (page.getHost().equals("127.0.0.1")) {
                    throw new IllegalStateException("a <details> the reader did not expect");
                }
                return pages.request(page, context);
            }
        };

        FollowedHost.Tally tally =
                following(List.of(described, unread), defective).follow(run);

        String broken = Host.of(URI.create(elsewhere)).name();
        assertThat(tally.described()).isEqualTo(1);
        assertThat(tally.failures())
                .containsExactly(new FollowedHost.Failure(
                        broken, "IllegalStateException: a <details> the reader did not expect"));
        assertThat(column("SELECT presence_state FROM radar.posting WHERE id = :id", unread))
                .isEqualTo("active");
        assertThat(column("SELECT count(*)::text FROM radar.posting_check WHERE posting_id = :id", unread))
                .as("no check is recorded, so the copy is due again")
                .isEqualTo("0");
        String outcome = """
                SELECT a.outcome FROM harvest.fetch_attempt a JOIN harvest.source s ON s.id = a.source_id
                WHERE s.key = :key AND a.run_id = :run""";
        assertThat(jdbc.sql(outcome)
                        .param("key", SourceRegistry.FOLLOWED + broken)
                        .param("run", run.value())
                        .query(String.class)
                        .single())
                .isEqualTo("parse_error");
    }

    private PostingId copy(BoardId board, RunId run, String path, String title) {
        return copy(board, run, EMPLOYER.baseUrl(), path, title);
    }

    private PostingId copy(BoardId board, RunId run, String employer, String path, String title) {
        PostingDraft summary = PostingDraft.titled(title)
                .withUrl(URI.create(employer + "/jobs/" + path))
                .withLocations(List.of("Bucuresti"))
                .withEmployer("ING HUBS B.V. AMSTERDAM - SUCURSALA BUCUREȘTI")
                .withField(PostingField.WORKPLACE, "on-site");
        SnapshotId snapshot = snapshots.store(
                UUID.randomUUID().toString().getBytes(UTF_8),
                Optional.empty(),
                Optional.empty(),
                Host.of(URI.create("https://" + aggregator + "/")));
        Instant read = clock.instant().minus(Duration.ofHours(1));
        return transactions.execute(status -> postings.record(
                        board,
                        run,
                        List.of(SeenPosting.provisional(employer + "/jobs/" + path, summary, snapshot, read)))
                .getFirst()
                .id());
    }

    // The report is stood in for: what it would show, with no twin, is these postings.
    private Following following(List<PostingId> shown) {
        return following(shown, pages);
    }

    private Following following(List<PostingId> shown, PostingPages read) {
        Findings stub = new Findings(null, null, clock) {
            @Override
            public Map<Long, List<Findings.Finding>> shown(
                    RuleSetVersionId dictionary, RuleSetVersionId attributes, Optional<RunId> changesAfter) {
                return Map.of(
                        1L,
                        shown.stream()
                                .map(posting -> new Findings.Finding(
                                        posting.value(),
                                        Findings.Section.MATCH,
                                        "Java Developer",
                                        Optional.empty(),
                                        Optional.empty(),
                                        "Bucharest",
                                        20,
                                        Optional.empty(),
                                        new RunId(1),
                                        List.of(),
                                        Optional.empty(),
                                        List.of(posting.value()),
                                        List.of()))
                                .toList());
            }
        };
        return new Following(
                stub,
                postings,
                presence,
                read,
                sources,
                attempts,
                hosts,
                rules,
                new FollowingProperties(400, 80, Duration.ofDays(3), Duration.ZERO, List.of()),
                clock,
                2);
    }

    private String column(String sql, PostingId posting) {
        return jdbc.sql(sql).param("id", posting.value()).query(String.class).single();
    }

    @AfterEach
    void forgetTheseHosts() {
        List<String> employers = List.of(
                Host.of(URI.create(EMPLOYER.baseUrl())).name(),
                Host.of(URI.create(EMPLOYER.baseUrl().replace("localhost", "127.0.0.1")))
                        .name());
        String boards = """
                SELECT b.id FROM radar.board b JOIN harvest.source s ON s.id = b.harvest_source_id
                WHERE s.host = :aggregator""";
        String postingsOf = "SELECT id FROM radar.posting WHERE board_id IN (" + boards + ")";
        String contents = "SELECT id FROM radar.posting_content WHERE posting_id IN (" + postingsOf + ")";
        String sourcesOf = "SELECT id FROM harvest.source WHERE host IN (:aggregator, :employers)";
        String attemptsOf = "SELECT id FROM harvest.fetch_attempt WHERE source_id IN (" + sourcesOf + ")";
        for (String statement : List.of(
                "DELETE FROM radar.score_term WHERE score_id IN (SELECT id FROM radar.score"
                        + " WHERE posting_content_id IN (" + contents + "))",
                "DELETE FROM radar.score WHERE posting_content_id IN (" + contents + ")",
                "DELETE FROM radar.skill_mention WHERE posting_content_id IN (" + contents + ")",
                "DELETE FROM radar.attribute WHERE posting_content_id IN (" + contents + ")",
                "DELETE FROM radar.posting_flag WHERE posting_id IN (" + postingsOf + ")",
                "DELETE FROM radar.posting_check WHERE posting_id IN (" + postingsOf + ")",
                "DELETE FROM radar.observation WHERE posting_id IN (" + postingsOf + ")",
                "DELETE FROM radar.presence_event WHERE posting_id IN (" + postingsOf + ")",
                "DELETE FROM radar.posting_content WHERE posting_id IN (" + postingsOf + ")",
                "DELETE FROM radar.posting WHERE board_id IN (" + boards + ")",
                "DELETE FROM radar.board WHERE id IN (" + boards + ")",
                "DELETE FROM harvest.fetch_page WHERE fetch_attempt_id IN (" + attemptsOf + ")",
                "DELETE FROM harvest.fetch_attempt WHERE source_id IN (" + sourcesOf + ")",
                "DELETE FROM harvest.robots_cache WHERE host IN (:aggregator, :employers)",
                "DELETE FROM harvest.source WHERE host IN (:aggregator, :employers)")) {
            jdbc.sql(statement)
                    .param("aggregator", aggregator)
                    .param("employers", employers)
                    .update();
        }
    }

    private static String fixture(String path) throws IOException {
        try (InputStream in = FollowingTest.class.getResourceAsStream("/fixtures/" + path)) {
            return new String(in.readAllBytes(), UTF_8);
        }
    }
}
