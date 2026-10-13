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
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private static final URI PAGE = URI.create("https://employer.example.org/jobs/42");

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
    private SnapshotId snapshot;
    private AttemptId first;
    private PostingId stays;
    private PostingId leaves;

    @BeforeEach
    void aBoardWithTwoPostings() {
        rows = new RadarRows(jdbc);
        board = rows.board(URI.create("https://boards.example.org/"), "feedvendor");
        snapshot = snapshots.store(
                UUID.randomUUID().toString().getBytes(UTF_8),
                Optional.empty(),
                Optional.empty(),
                Host.of(URI.create("https://boards.example.org/")));
        List<Postings.Recorded> recorded =
                record(PostingDraft.titled("Java Developer"), PostingDraft.titled("Kotlin Developer"));
        stays = recorded.get(0).id();
        leaves = recorded.get(1).id();
        first = attempt();
        presence.observe(board.board(), first, READ, recorded, true, Set.of());
    }

    @Test
    void countsAPostingMissingOnlyFromACompleteListing() {
        presence.observe(board.board(), attempt(), READ.plusSeconds(3600), seen(stays), false, Set.of());
        assertThat(streak(leaves))
                .as("a partial listing is no evidence of absence (invariant 3)")
                .isZero();

        presence.observe(board.board(), attempt(), READ.plusSeconds(7200), seen(stays), true, Set.of());
        assertThat(streak(leaves)).isEqualTo(1);
        assertThat(streak(stays)).isZero();
    }

    @Test
    void endsAPostingAfterThreeCompleteListingsWithoutIt() {
        for (int run = 1; run <= 3; run++) {
            presence.observe(board.board(), attempt(), READ.plusSeconds(3600L * run), seen(stays), true, Set.of());
        }

        assertThat(state(leaves)).isEqualTo("gone");
        assertThat(state(stays)).isEqualTo("active");
    }

    @Test
    void bringsAReturningPostingBackAsTheSamePosting() {
        for (int run = 1; run <= 3; run++) {
            presence.observe(board.board(), attempt(), READ.plusSeconds(3600L * run), seen(stays), true, Set.of());
        }

        presence.observe(board.board(), attempt(), READ.plusSeconds(4 * 3600), seen(stays, leaves), true, Set.of());

        // ADR-0005 rule 6: reappearance is not a new entity.
        assertThat(state(leaves)).isEqualTo("active");
        assertThat(streak(leaves)).isZero();
    }

    @Test
    void recordsWhatAppearedWithTheVersionItAppearedIn() {
        assertThat(events(stays)).containsExactly("appeared with content");
        assertThat(events(leaves)).containsExactly("appeared with content");
        assertThat(eventsOf(first)).isEqualTo(2);
    }

    @Test
    void recordsADisappearanceOnceAndAReturnAfterIt() {
        for (int run = 1; run <= 4; run++) {
            presence.observe(board.board(), attempt(), READ.plusSeconds(3600L * run), seen(stays), true, Set.of());
        }
        presence.observe(board.board(), attempt(), READ.plusSeconds(5 * 3600), seen(stays, leaves), true, Set.of());

        assertThat(events(leaves))
                .as("gone on the third complete listing without it, not again on the fourth (ADR-0016 point 3)")
                .containsExactly("appeared with content", "disappeared", "reappeared");
        assertThat(events(stays)).containsExactly("appeared with content");
    }

    @Test
    void recordsNoDisappearanceFromAPartialListing() {
        for (int run = 1; run <= 4; run++) {
            presence.observe(board.board(), attempt(), READ.plusSeconds(3600L * run), seen(stays), false, Set.of());
        }

        assertThat(events(leaves)).as("invariant 3").containsExactly("appeared with content");
    }

    @Test
    void recordsAChangeOfContentButNotAFirstDescription() {
        List<Postings.Recorded> described =
                record(PostingDraft.titled("Java Developer").withDescription("Java and Spring."));
        presence.observe(board.board(), attempt(), READ.plusSeconds(3600), described, true, Set.of());
        assertThat(events(stays))
                .as("a description read from the posting's own page after the listing named it is not a change")
                .containsExactly("appeared with content");

        List<Postings.Recorded> rewritten =
                record(PostingDraft.titled("Java Developer").withDescription("Java, Spring and Kafka."));
        presence.observe(board.board(), attempt(), READ.plusSeconds(7200), rewritten, true, Set.of());

        assertThat(events(stays)).containsExactly("appeared with content", "changed with content");
    }

    @Test
    void leavesAPostingAListingCountsAndDoesNotShowAsItWas() {
        presence.observe(board.board(), attempt(), READ.plusSeconds(3600), seen(stays), true, Set.of(leaves));

        assertThat(streak(leaves))
                .as("a posting the listing withholds is not missing from it (invariant 3)")
                .isZero();
        assertThat(jdbc.sql("SELECT last_confirmed_at = :at FROM radar.posting WHERE id = :id")
                        .param("at", OffsetDateTime.parse("2026-09-30T12:00:00Z"))
                        .param("id", leaves.value())
                        .query(Boolean.class)
                        .single())
                .as("and is not confirmed by it either")
                .isTrue();
        assertThat(events(leaves)).containsExactly("appeared with content");

        presence.observe(board.board(), attempt(), READ.plusSeconds(7200), seen(stays), true, Set.of());

        assertThat(streak(leaves))
                .as("once the listing no longer counts it, its absence is evidence")
                .isEqualTo(1);
    }

    @Test
    void endsAPostingItsOwnPageAnswersAbsent() {
        boolean ended = presence.checked(leaves, attempt(), PAGE, READ.plusSeconds(3600), PageVerdict.ABSENT);

        assertThat(ended).isTrue();
        assertThat(state(leaves)).isEqualTo("gone");
        assertThat(events(leaves)).containsExactly("appeared with content", "disappeared");
        assertThat(verdicts(leaves)).containsExactly("absent");
    }

    @Test
    void endsAPostingOnASignOfClosingOnlyWhenTheCheckBeforeFoundOneToo() {
        boolean once = presence.checked(leaves, attempt(), PAGE, READ.plusSeconds(3600), PageVerdict.MOVED_AWAY);
        assertThat(once).as("a redirect to the home page is a sign, not proof").isFalse();
        assertThat(state(leaves)).isEqualTo("active");

        boolean twice = presence.checked(leaves, attempt(), PAGE, READ.plusSeconds(7200), PageVerdict.CLOSED_TEXT);

        assertThat(twice).isTrue();
        assertThat(state(leaves)).isEqualTo("gone");
    }

    @Test
    void neitherEndsNorConfirmsAPostingOnAnUnansweredCheck() {
        presence.checked(leaves, attempt(), PAGE, READ.plusSeconds(3600), PageVerdict.MOVED_AWAY);
        presence.checked(leaves, attempt(), PAGE, READ.plusSeconds(7200), PageVerdict.REFUSED);
        presence.checked(leaves, attempt(), PAGE, READ.plusSeconds(9000), PageVerdict.MOVED_AWAY);

        // The refusal between the two signs broke the run of them: invariant 3, an error says nothing.
        assertThat(state(leaves)).isEqualTo("active");
        assertThat(presence.lastChecked(List.of(leaves, stays)))
                .containsOnlyKeys(leaves)
                .containsValue(READ.plusSeconds(9000));
    }

    @Test
    void confirmsAPostingItsOwnPageDescribes() {
        AttemptId check = attempt();
        presence.checked(stays, check, PAGE, READ.plusSeconds(3600), PageVerdict.DESCRIBED);

        assertThat(jdbc.sql("SELECT last_confirmed_at = :at FROM radar.posting WHERE id = :id")
                        .param("at", OffsetDateTime.parse("2026-09-30T13:00:00Z"))
                        .param("id", stays.value())
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(presence.describedAt(stays, READ.plusSeconds(3600))).isTrue();
        assertThat(presence.checks(check)).containsExactly(new Presence.Check(stays, PAGE));
    }

    @Test
    void keepsAPostingItsPageEndedGoneWhateverAnIncompleteListingSays() {
        presence.checked(leaves, attempt(), PAGE, READ.plusSeconds(3600), PageVerdict.ABSENT);

        presence.observe(board.board(), attempt(), READ.plusSeconds(7200), seen(stays, leaves), false, Set.of());
        assertThat(state(leaves))
                .as("an aggregator lists closed postings for weeks (ADR-0026)")
                .isEqualTo("gone");

        presence.observe(board.board(), attempt(), READ.plusSeconds(9000), seen(stays, leaves), true, Set.of());
        assertThat(state(leaves)).as("a complete listing is evidence").isEqualTo("active");
    }

    private List<String> verdicts(PostingId posting) {
        return jdbc.sql("SELECT verdict FROM radar.posting_check WHERE posting_id = :id ORDER BY id")
                .param("id", posting.value())
                .query(String.class)
                .list();
    }

    private List<Postings.Recorded> record(PostingDraft... drafts) {
        String[] ids = {"stays", "leaves"};
        List<SeenPosting> seen = new ArrayList<>();
        for (int i = 0; i < drafts.length; i++) {
            seen.add(SeenPosting.read(ids[i], drafts[i], snapshot, READ));
        }
        RunId run = rows.run();
        return postings.record(board.board(), run, seen);
    }

    private static List<Postings.Recorded> seen(PostingId... ids) {
        return Arrays.stream(ids)
                .map(id -> new Postings.Recorded(id, "id-" + id.value(), false, Optional.empty(), false))
                .toList();
    }

    private AttemptId attempt() {
        return rows.attempt(rows.run(), board.source());
    }

    private List<String> events(PostingId posting) {
        String sql = """
                SELECT kind || CASE WHEN content_id IS NULL THEN '' ELSE ' with content' END
                FROM radar.presence_event WHERE posting_id = :id ORDER BY occurred_at, id""";
        return jdbc.sql(sql).param("id", posting.value()).query(String.class).list();
    }

    private int eventsOf(AttemptId attempt) {
        return jdbc.sql("SELECT count(*) FROM radar.presence_event WHERE fetch_attempt_id = :attempt")
                .param("attempt", attempt.value())
                .query(Integer.class)
                .single();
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
