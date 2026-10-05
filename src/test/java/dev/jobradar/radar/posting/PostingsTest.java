package dev.jobradar.radar.posting;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.radar.company.BoardId;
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
class PostingsTest {

    private static final Instant READ = Instant.parse("2026-09-30T12:00:00Z");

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
    void recordsAPostingOnceAndAContentVersionOnlyWhenItChanges() {
        PostingDraft draft = PostingDraft.titled("Senior Java Developer").withDescription("Java and Spring.");

        Postings.Recorded first = postings.record(board, run, List.of(SeenPosting.read("42", draft, snapshot, READ)))
                .getFirst();
        Postings.Recorded again = postings.record(board, run, List.of(SeenPosting.read("42", draft, snapshot, READ)))
                .getFirst();
        Postings.Recorded changed = postings.record(
                        board,
                        run,
                        List.of(SeenPosting.read(
                                "42", draft.withDescription("Java, Spring, Kafka."), snapshot, READ.plusSeconds(60))))
                .getFirst();

        assertThat(first.isNew()).isTrue();
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(again.addedContent()).as("an unchanged posting adds no row").isEmpty();
        assertThat(changed.addedContent()).isPresent();
        assertThat(postings.latestContent(first.id())).isEqualTo(changed.addedContent());
    }

    @Test
    void keepsTheSameIdentityOnAnotherBoardApart() {
        BoardId other = new RadarRows(jdbc)
                .board(URI.create("https://other.example.org/"), "feedvendor")
                .board();
        PostingDraft draft = PostingDraft.titled("Senior Java Developer");

        PostingId here = postings.record(board, run, List.of(SeenPosting.read("42", draft, snapshot, READ)))
                .getFirst()
                .id();
        PostingId there = postings.record(other, run, List.of(SeenPosting.read("42", draft, snapshot, READ)))
                .getFirst()
                .id();

        // Identity is the board and the provider's id, nothing else (ADR-0004).
        assertThat(there).isNotEqualTo(here);
    }

    @Test
    void neverLetsASummaryReplaceADescription() {
        PostingDraft described = PostingDraft.titled("Java Developer").withDescription("The whole posting.");
        PostingDraft summary = PostingDraft.titled("Java Developer");
        postings.record(board, run, List.of(SeenPosting.read("7", described, snapshot, READ)));

        Postings.Recorded later = postings.record(
                        board, run, List.of(SeenPosting.provisional("7", summary, snapshot, READ.plusSeconds(60))))
                .getFirst();
        Postings.Recorded unknown = postings.record(
                        board, run, List.of(SeenPosting.provisional("8", summary, snapshot, READ)))
                .getFirst();

        assertThat(later.addedContent()).isEmpty();
        assertThat(unknown.addedContent())
                .as("a posting never read before is known by its summary")
                .isPresent();
    }

    @Test
    void letsASummaryStandInUntilAPageDescribesThePosting() {
        PostingDraft summary = PostingDraft.titled("Java Developer");
        postings.record(board, run, List.of(SeenPosting.provisional("15", summary, snapshot, READ)));

        Postings.Recorded renamed = postings.record(
                        board,
                        run,
                        List.of(SeenPosting.provisional(
                                "15", PostingDraft.titled("Senior Java Developer"), snapshot, READ.plusSeconds(60))))
                .getFirst();

        // Nothing better is known of it: the listing's word is the posting's until a page says more (ADR-0026).
        assertThat(renamed.addedContent()).isPresent();
    }

    @Test
    void keepsTheIdentifierAPageStatesWithThePostingNotItsContent() {
        PostingDraft draft = PostingDraft.titled("Java Developer").withDescription("Java and Spring.");
        Postings.Recorded first = record("16", draft, READ);

        Postings.Recorded identified =
                record("16", draft.withField(PostingField.IDENTIFIER, "REQ-10117860"), READ.plusSeconds(60));

        assertThat(identified.addedContent())
                .as("an identifier is not something the posting says: no new version")
                .isEmpty();
        assertThat(jdbc.sql("SELECT stated_identifier FROM radar.posting WHERE id = :id")
                        .param("id", first.id().value())
                        .query(String.class)
                        .single())
                .isEqualTo("REQ-10117860");
    }

    @Test
    void findsTheCopiesWhosePageIsWorthReading() {
        RadarRows rows = new RadarRows(jdbc);
        BoardId aggregator = rows.board(URI.create("https://aggregator.example.org/"), "feedvendor")
                .board();
        jdbc.sql("UPDATE radar.board SET declares_complete = false WHERE id = :id")
                .param("id", aggregator.value())
                .update();
        PostingDraft linked = PostingDraft.titled("Java Developer")
                .withUrl(URI.create("https://careers.employer.example.org/jobs/42"))
                .withField(PostingField.WORKPLACE, "on-site");
        PostingId copy = postings.record(aggregator, run, List.of(SeenPosting.provisional("c", linked, snapshot, READ)))
                .getFirst()
                .id();
        PostingId unlinked = postings.record(
                        aggregator,
                        run,
                        List.of(SeenPosting.provisional("u", PostingDraft.titled("Kotlin Developer"), snapshot, READ)))
                .getFirst()
                .id();
        PostingId whole = record("17", linked, READ).id();

        List<Postings.Copy> copies = postings.copies(List.of(copy, unlinked, whole));

        assertThat(copies)
                .as("a complete board's own posting is evidence enough; one without a link cannot be followed")
                .containsExactly(new Postings.Copy(
                        copy, aggregator, "c", URI.create("https://careers.employer.example.org/jobs/42"), false));
        assertThat(postings.latestDraft(copy))
                .hasValueSatisfying(latest -> assertThat(latest.draft()).isEqualTo(linked));
    }

    @Test
    void leavesAListedPostingThatWasNeverReadForLater() {
        List<Postings.Recorded> recorded =
                postings.record(board, run, List.of(SeenPosting.listed("9", snapshot, READ, Optional.empty())));

        assertThat(recorded).isEmpty();
    }

    @Test
    void dropsAPublicationDateLaterThanTheReading() {
        PostingDraft tomorrow = PostingDraft.titled("Java Developer")
                .withPublished(new PostingDraft.Publication(READ.plusSeconds(86_400), PostingDraft.DateSource.MARKUP));

        Postings.Recorded recorded = postings.record(
                        board, run, List.of(SeenPosting.read("10", tomorrow, snapshot, READ)))
                .getFirst();

        assertThat(postings.content(recorded.addedContent().orElseThrow()).publishedAt())
                .isEmpty();
    }

    @Test
    void takesALaterDateOrNoneForTheSamePosting() {
        PostingDraft draft = PostingDraft.titled("Java Developer").withDescription("Java and Spring.");
        Instant published = READ.minusSeconds(5 * 86_400);
        Postings.Recorded first = record("12", dated(draft, published), READ);

        // One board stamps every page with the day it served it: the same posting, read again, is not a change.
        Postings.Recorded redated = record("12", dated(draft, READ.plusSeconds(86_400)), READ.plusSeconds(86_400));
        Postings.Recorded undated = record("12", draft, READ.plusSeconds(2 * 86_400));

        assertThat(redated.addedContent()).isEmpty();
        assertThat(redated.changed()).isFalse();
        assertThat(undated.addedContent()).isEmpty();
        assertThat(postings.content(postings.latestContent(first.id()).orElseThrow())
                        .publishedAt())
                .contains(published);
    }

    @Test
    void takesADateThatAppearsOrMovesBackAsNews() {
        PostingDraft draft = PostingDraft.titled("Java Developer").withDescription("Java and Spring.");
        record("13", draft, READ);

        Postings.Recorded dated = record("13", dated(draft, READ.minusSeconds(86_400)), READ.plusSeconds(60));
        Postings.Recorded earlier = record("13", dated(draft, READ.minusSeconds(3 * 86_400)), READ.plusSeconds(120));

        assertThat(dated.addedContent()).isPresent();
        assertThat(earlier.addedContent()).isPresent();
    }

    @Test
    void takesItsPlacesInAnotherOrderForTheSamePosting() {
        PostingDraft draft = PostingDraft.titled("Java Developer").withLocations(List.of("Bucharest", "Cluj-Napoca"));
        record("14", draft, READ);

        Postings.Recorded reordered =
                record("14", draft.withLocations(List.of("Cluj-Napoca", "Bucharest")), READ.plusSeconds(60));
        Postings.Recorded moved =
                record("14", draft.withLocations(List.of("Cluj-Napoca", "Bucharest", "Iasi")), READ.plusSeconds(120));

        assertThat(reordered.addedContent()).isEmpty();
        assertThat(moved.addedContent()).as("a place more is a change").isPresent();
    }

    @Test
    void recordsTheLastmodAPageWasReadUnder() {
        Instant lastmod = Instant.parse("2026-09-29T00:00:00Z");
        SeenPosting seen = new SeenPosting(
                "11", Optional.of(PostingDraft.titled("Java Developer")), snapshot, READ, Optional.of(lastmod), false);

        postings.record(board, run, List.of(seen));

        assertThat(postings.known(board).get("11").indexLastmod()).contains(lastmod);
    }

    private Postings.Recorded record(String externalId, PostingDraft draft, Instant at) {
        return postings.record(board, run, List.of(SeenPosting.read(externalId, draft, snapshot, at)))
                .getFirst();
    }

    private static PostingDraft dated(PostingDraft draft, Instant published) {
        return draft.withPublished(new PostingDraft.Publication(published, PostingDraft.DateSource.MARKUP));
    }
}
