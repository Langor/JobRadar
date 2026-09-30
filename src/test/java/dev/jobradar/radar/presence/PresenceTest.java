package dev.jobradar.radar.presence;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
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
class PresenceTest {

    private static final Instant READ = Instant.parse("2026-09-30T12:00:00Z");

    @Autowired
    private Presence presence;

    @Autowired
    private Postings postings;

    @Autowired
    private SnapshotStore snapshots;

    @Autowired
    private JdbcClient jdbc;

    private RadarRows rows;
    private RadarRows.Registered board;
    private PostingId stays;
    private PostingId leaves;

    @BeforeEach
    void aBoardWithTwoPostings() {
        rows = new RadarRows(jdbc);
        board = rows.board(URI.create("https://boards.example.org/"), "feedvendor");
        SnapshotId snapshot = snapshots.store(
                UUID.randomUUID().toString().getBytes(UTF_8),
                Optional.empty(),
                Optional.empty(),
                Host.of(URI.create("https://boards.example.org/")));
        RunId run = rows.run();
        List<Postings.Recorded> recorded = postings.record(
                board.board(),
                run,
                List.of(
                        SeenPosting.read("stays", PostingDraft.titled("Java Developer"), snapshot, READ),
                        SeenPosting.read("leaves", PostingDraft.titled("Kotlin Developer"), snapshot, READ)));
        stays = recorded.get(0).id();
        leaves = recorded.get(1).id();
        presence.observe(board.board(), attempt(), READ, List.of(stays, leaves), true);
    }

    @Test
    void countsAPostingMissingOnlyFromACompleteListing() {
        presence.observe(board.board(), attempt(), READ.plusSeconds(3600), List.of(stays), false);
        assertThat(streak(leaves))
                .as("a partial listing is no evidence of absence (invariant 3)")
                .isZero();

        presence.observe(board.board(), attempt(), READ.plusSeconds(7200), List.of(stays), true);
        assertThat(streak(leaves)).isEqualTo(1);
        assertThat(streak(stays)).isZero();
    }

    @Test
    void endsAPostingAfterThreeCompleteListingsWithoutIt() {
        for (int run = 1; run <= 3; run++) {
            presence.observe(board.board(), attempt(), READ.plusSeconds(3600L * run), List.of(stays), true);
        }

        assertThat(state(leaves)).isEqualTo("gone");
        assertThat(state(stays)).isEqualTo("active");
    }

    @Test
    void bringsAReturningPostingBackAsTheSamePosting() {
        for (int run = 1; run <= 3; run++) {
            presence.observe(board.board(), attempt(), READ.plusSeconds(3600L * run), List.of(stays), true);
        }

        presence.observe(board.board(), attempt(), READ.plusSeconds(4 * 3600), List.of(stays, leaves), true);

        // ADR-0005 rule 6: reappearance is not a new entity.
        assertThat(state(leaves)).isEqualTo("active");
        assertThat(streak(leaves)).isZero();
    }

    private AttemptId attempt() {
        return rows.attempt(rows.run(), board.source());
    }

    private int streak(PostingId posting) {
        return jdbc.sql("SELECT missing_streak FROM radar.posting WHERE id = :id")
                .param("id", posting.value())
                .query(Integer.class)
                .single();
    }

    private String state(PostingId posting) {
        return jdbc.sql("SELECT presence_state FROM radar.posting WHERE id = :id")
                .param("id", posting.value())
                .query(String.class)
                .single();
    }
}
