package dev.jobradar.radar.report;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.RadarRows;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class ReportDataTest {

    private static final Instant READ = Instant.parse("2026-10-05T09:00:00Z");
    // No interpretation is stored in these tests, so no version has results to read.
    private static final RuleSetVersionId NONE = new RuleSetVersionId(Long.MAX_VALUE);

    @Autowired
    private ReportData data;

    @Autowired
    private Postings postings;

    @Autowired
    private SnapshotStore snapshots;

    @Autowired
    private JdbcClient jdbc;

    private BoardId board;
    private RunId run;
    private SnapshotId snapshot;

    @BeforeEach
    void registerABoard() {
        RadarRows rows = new RadarRows(jdbc);
        board = rows.board(URI.create("https://boards.example.org/"), "feedvendor")
                .board();
        run = rows.run();
        snapshot = snapshots.store(
                UUID.randomUUID().toString().getBytes(UTF_8),
                Optional.empty(),
                Optional.empty(),
                Host.of(URI.create("https://boards.example.org/")));
    }

    @Test
    void datesAPostingByTheEarliestDateItStated() {
        Instant first = Instant.parse("2026-08-05T00:00:00Z");
        PostingDraft draft = PostingDraft.titled("Senior Java Developer").withDescription("Java and Spring.");
        PostingId posting = record(dated(draft, first), READ.minusSeconds(86_400));
        // It changed, and the board moved its date forward with the change.
        record(dated(draft.withDescription("Java, Spring, Kafka."), READ.minusSeconds(3600)), READ);

        Vacancy vacancy = only(posting);

        assertThat(vacancy.title()).isEqualTo("Senior Java Developer");
        assertThat(vacancy.published()).contains(first);
    }

    private PostingId record(PostingDraft draft, Instant at) {
        return postings.record(board, run, List.of(SeenPosting.read("42", draft, snapshot, at)))
                .getFirst()
                .id();
    }

    private Vacancy only(PostingId posting) {
        return data.vacancies(NONE, NONE, Optional.empty()).stream()
                .filter(vacancy -> vacancy.posting().equals(posting))
                .findFirst()
                .orElseThrow();
    }

    private static PostingDraft dated(PostingDraft draft, Instant published) {
        return draft.withPublished(new PostingDraft.Publication(published, PostingDraft.DateSource.PROVIDER_FIELD));
    }
}
