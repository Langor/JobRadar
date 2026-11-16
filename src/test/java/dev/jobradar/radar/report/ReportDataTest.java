package dev.jobradar.radar.report;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.migration.MarketRows;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.interpretation.CommittedRules;
import dev.jobradar.radar.interpretation.NormalisationRules;
import dev.jobradar.radar.interpretation.Normaliser;
import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.radar.posting.Linking;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.RadarRows;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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

    @Autowired
    private Linking linking;

    @Autowired
    private RuleSets ruleSets;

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

    @Test
    void takesNoDateLaterThanTheReadThatStatedIt() {
        PostingDraft draft = PostingDraft.titled("Regular Java Developer").withDescription("Java.");
        PostingId posting = record(draft, READ.minusSeconds(86_400));
        record(draft.withDescription("Java and Spring."), READ);
        // A version stored before such dates were refused holds one two days after it was read.
        String earlier = """
                UPDATE radar.posting_content
                SET published_at = observed_at + interval '2 days', published_at_provenance = 'markup'
                WHERE posting_id = :posting AND observed_at < :read""";
        jdbc.sql(earlier)
                .param("posting", posting.value())
                .param("read", OffsetDateTime.ofInstant(READ, ZoneOffset.UTC))
                .update();

        assertThat(only(posting).published()).isEmpty();
    }

    @Test
    void showsOnePositionSeenInTwoSourcesOnceUnderItsEmployer() {
        RadarRows rows = new RadarRows(jdbc);
        BoardId employer = rows.companyBoard(
                        URI.create("https://jobs.employer.example.org/"), "Endava", "ENDAVA ROMANIA SRL")
                .board();
        PostingDraft own = PostingDraft.titled("Senior Java Developer").withDescription("Java, Spring and Kafka.");
        PostingDraft copy = PostingDraft.titled("Senior Java Developer (m/f/d)").withEmployer("ENDAVA ROMANIA S.R.L.");
        PostingDraft alone = PostingDraft.titled("Java Technical Lead").withEmployer("Endava Romania SRL");
        PostingId original = record(employer, "1", own, READ);
        PostingId copied = record(board, "2", copy, READ);
        PostingId other = record(board, "3", alone, READ);
        NormalisationRules rules = CommittedRules.normalisation();
        linking.link(
                new Normaliser(rules),
                ruleSets.register(RuleSetKind.NORMALISATION, rules).version(),
                NONE);

        List<Vacancy> vacancies = data.vacancies(NONE, NONE, Optional.empty()).stream()
                .filter(vacancy -> List.of(original, copied, other).contains(vacancy.posting()))
                .toList();

        assertThat(vacancies).hasSize(2);
        Vacancy linked = only(original);
        assertThat(linked.postings()).containsExactly(original, copied);
        assertThat(linked.alsoOn()).extracting(Vacancy.Elsewhere::source).containsExactly("boards.example.org");
        // The aggregator's own name for the employer, read as the company it goes by.
        assertThat(only(other).employer()).contains("Endava");
    }

    @Test
    void readsWhatFollowingDidOnEachHostAndWhereCopiesLink() {
        RadarRows rows = new RadarRows(jdbc);
        String link = "https://tenant.wd3.example-ats.com/en-US/Site/job/Bucharest/Java_REQ-1";
        PostingId copy =
                record(board, "copy", PostingDraft.titled("Java Developer").withUrl(URI.create(link)), READ);
        RadarRows.Registered host =
                rows.board(URI.create("https://employer-" + UUID.randomUUID() + ".example.org/"), "x");
        jdbc.sql("""
                        INSERT INTO radar.posting_check (posting_id, fetch_attempt_id, url, checked_at, verdict)
                        VALUES (:posting, :attempt, :url, :at, 'described')""")
                .param("posting", copy.value())
                .param("attempt", rows.attempt(run, host.source()).value())
                .param("url", link)
                .param("at", OffsetDateTime.ofInstant(READ, ZoneOffset.UTC))
                .update();

        assertThat(data.followed(Optional.of(run))).singleElement().satisfies(followed -> {
            assertThat(followed.pages()).isEqualTo(1);
            assertThat(followed.described()).isEqualTo(1);
            assertThat(followed.robots()).isEqualTo("unknown");
        });
        assertThat(data.followed(Optional.empty()))
                .as("a rebuild shows the latest run that followed any")
                .isNotEmpty();
        assertThat(data.copyLinks()).contains(link);
        assertThat(data.configuredBoards()).anyMatch(configured -> configured.startsWith("feedvendor:test-"));
    }

    @Test
    void aValueEffectiveByTwoProvenancesIsOneValue() {
        PostingId posting = record(PostingDraft.titled("Java Developer"), READ);
        long version = new MarketRows(jdbc).ruleSet("attribute_precedence");
        // A remote board's field opens the posting to Romania, and so does its description.
        String attribute = """
                INSERT INTO radar.attribute (posting_content_id, attribute, value, provenance, confidence, evidence,
                                             rules_version_id, is_effective)
                SELECT id, 'remote_scope', 'RO', :provenance, 'high', '{}', :version, true
                FROM radar.posting_content WHERE posting_id = :posting""";
        for (String provenance : List.of("provider_field", "text_inference")) {
            jdbc.sql(attribute)
                    .param("provenance", provenance)
                    .param("version", version)
                    .param("posting", posting.value())
                    .update();
        }

        Vacancy vacancy = data.vacancies(NONE, new RuleSetVersionId(version), Optional.empty()).stream()
                .filter(found -> found.posting().equals(posting))
                .findFirst()
                .orElseThrow();

        assertThat(vacancy.values("remote_scope")).containsExactly("RO");
    }

    private PostingId record(PostingDraft draft, Instant at) {
        return record(board, "42", draft, at);
    }

    private PostingId record(BoardId on, String externalId, PostingDraft draft, Instant at) {
        return postings.record(on, run, List.of(SeenPosting.read(externalId, draft, snapshot, at)))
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
