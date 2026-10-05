package dev.jobradar.radar.posting;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.interpretation.CommittedRules;
import dev.jobradar.radar.interpretation.NormalisationRules;
import dev.jobradar.radar.interpretation.Normaliser;
import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.RadarRows;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class LinkingTest {

    private static final Instant READ = Instant.parse("2026-10-05T09:00:00Z");
    // No attribute is derived in these tests, so no place is known and none contradicts another.
    private static final RuleSetVersionId NO_ATTRIBUTES = new RuleSetVersionId(Long.MAX_VALUE);

    @Autowired
    private Linking linking;

    @Autowired
    private Postings postings;

    @Autowired
    private SnapshotStore snapshots;

    @Autowired
    private RuleSets ruleSets;

    @Autowired
    private JdbcClient jdbc;

    private BoardId employer;
    private BoardId aggregator;
    private RunId run;
    private SnapshotId snapshot;
    private Normaliser normaliser;
    private RuleSetVersionId normalisation;

    @BeforeEach
    void boards() {
        RadarRows rows = new RadarRows(jdbc);
        employer = rows.companyBoard(URI.create("https://jobs.vendor.example.com/"), "Endava", "ENDAVA ROMANIA SRL")
                .board();
        aggregator = rows.board(URI.create("https://aggregator.example.org/"), "aggregatorvendor")
                .board();
        run = rows.run();
        snapshot = snapshots.store(
                UUID.randomUUID().toString().getBytes(UTF_8),
                Optional.empty(),
                Optional.empty(),
                Host.of(URI.create("https://jobs.vendor.example.com/")));
        NormalisationRules rules = CommittedRules.normalisation();
        normaliser = new Normaliser(rules);
        normalisation = ruleSets.register(RuleSetKind.NORMALISATION, rules).version();
    }

    @Test
    void linksACopyByTheAddressItLeadsToAndGroupsBoth() {
        PostingId original = record(
                employer,
                "744000152664779",
                PostingDraft.titled("Senior Java Developer")
                        .withUrl(URI.create("https://jobs.vendor.example.com/Endava/744000152664779")));
        PostingId copy = record(
                aggregator,
                "https://www.vendor.example.com/Endava/744000152664779",
                PostingDraft.titled("Senior Java Developer")
                        .withUrl(URI.create("https://www.vendor.example.com/Endava/744000152664779"))
                        .withEmployer("ENDAVA ROMANIA SRL"));
        long copysOwnGroup = group(copy);

        Linking.Linked linked = linking.link(normaliser, normalisation, NO_ATTRIBUTES);

        assertThat(linked.byAddress()).isEqualTo(1);
        assertThat(link(copy, original)).containsEntry("by", "address");
        assertThat(group(copy)).isEqualTo(group(original));
        assertThat(count("SELECT count(*) FROM radar.vacancy_group WHERE id = " + copysOwnGroup))
                .as("the group the copy left, empty now")
                .isZero();
    }

    @Test
    void linksPostingsAlikeOnTwoBoardsByTheNameTheEmployerGoesBy() {
        PostingId original = record(employer, "1", PostingDraft.titled("Senior Backend Engineer_Spring Security"));
        PostingId copy = record(
                aggregator,
                "2",
                PostingDraft.titled("Senior Backend Engineer_Spring Security (Remote, RO)")
                        .withEmployer("Endava Romania S.R.L."));

        Linking.Linked linked = linking.link(normaliser, normalisation, NO_ATTRIBUTES);

        assertThat(linked.bySimilarity()).isEqualTo(1);
        assertThat(link(copy, original)).containsEntry("by", "similarity").containsEntry("normalisation_version", (int)
                normalisation.value());
        assertThat(key(copy)).isEqualTo(key(original)).startsWith("company:endava");
        assertThat(group(copy)).isEqualTo(group(original));
    }

    @Test
    void keepsAnEmployerNoCompanyGoesByToItself() {
        record(employer, "1", PostingDraft.titled("Java Developer"));
        PostingId other = record(
                aggregator, "2", PostingDraft.titled("Java Developer").withEmployer("Deutsche Bahn Cargo Romania SRL"));

        Linking.Linked linked = linking.link(normaliser, normalisation, NO_ATTRIBUTES);

        assertThat(linked.bySimilarity()).isZero();
        assertThat(key(other)).isEqualTo("name:deutsche bahn cargo romania|java developer");
    }

    @Test
    void changesNothingWhenNothingChanged() {
        record(employer, "1", PostingDraft.titled("Senior Java Developer"));
        record(aggregator, "2", PostingDraft.titled("Senior Java Developer").withEmployer("Endava"));
        linking.link(normaliser, normalisation, NO_ATTRIBUTES);

        Linking.Linked again = linking.link(normaliser, normalisation, NO_ATTRIBUTES);

        assertThat(again).isEqualTo(new Linking.Linked(0, 0, 0, 0, 0, 0));
    }

    @Test
    void linksACopyByTheIdentifierTheEmployersPageStates() {
        PostingId original = record(
                employer,
                "careers.example.com/en/job/bucharest/senior-java-developer/3121/45356778048",
                PostingDraft.titled("Senior Java Developer").withField(PostingField.IDENTIFIER, "REQ-10117860"));
        PostingId copy = record(
                aggregator,
                "https://tenant.ats.example.net/en-US/SITE/job/Senior-Java-Developer_REQ-10117860",
                PostingDraft.titled("Java Engineer, Senior")
                        .withUrl(URI.create(
                                "https://tenant.ats.example.net/en-US/SITE/job/Senior-Java-Developer_REQ-10117860"))
                        .withEmployer("ENDAVA ROMANIA SRL"));

        Linking.Linked linked = linking.link(normaliser, normalisation, NO_ATTRIBUTES);

        // Another host, another title: the requisition the employer's page states is the evidence.
        assertThat(linked.byIdentifier()).isEqualTo(1);
        assertThat(link(copy, original)).containsEntry("by", "identifier");
        assertThat(group(copy)).isEqualTo(group(original));
    }

    @Test
    void groupsAPostingPublishedAgainWithTheOneItReplaced() {
        PostingId left = record(employer, "1", PostingDraft.titled("Senior Java Developer"));
        jdbc.sql("""
                        UPDATE radar.posting SET missing_streak = 1, last_confirmed_at = '2026-10-01T09:00:00Z'
                        WHERE id = :id""").param("id", left.value()).update();
        RunId later = new RadarRows(jdbc).run();
        jdbc.sql("UPDATE harvest.run SET started_at = '2026-10-03T09:00:00Z' WHERE id = :id")
                .param("id", later.value())
                .update();
        PostingId again = postings.record(
                        employer,
                        later,
                        List.of(SeenPosting.read("2", PostingDraft.titled("Senior Java Developer"), snapshot, READ)))
                .getFirst()
                .id();

        Linking.Linked linked = linking.link(normaliser, normalisation, NO_ATTRIBUTES);

        // ADR-0004 case 2: the board's own two postings, one gone from its listing, are one vacancy.
        assertThat(linked.continued()).isEqualTo(1);
        assertThat(group(again)).isEqualTo(group(left));
        assertThat(count("SELECT count(*) FROM radar.posting_link WHERE kind = 'continuation' AND from_posting_id = "
                        + again.value() + " AND to_posting_id = " + left.value()))
                .isEqualTo(1);
    }

    @Test
    void keepsALinkWhenTheCopyIsGoneAndTheRulesChange() {
        PostingId original = record(employer, "1", PostingDraft.titled("Senior Java Developer"));
        PostingId copy = record(
                aggregator, "2", PostingDraft.titled("Senior Java Developer").withEmployer("Endava"));
        linking.link(normaliser, normalisation, NO_ATTRIBUTES);
        jdbc.sql("UPDATE radar.posting SET presence_state = 'gone', gone_at = last_confirmed_at WHERE id = :id")
                .param("id", copy.value())
                .update();
        NormalisationRules other = new NormalisationRules(
                new NormalisationRules.Employer(List.of("srl")), new NormalisationRules.Title(List.of()));

        linking.link(
                new Normaliser(other),
                ruleSets.register(RuleSetKind.NORMALISATION, other).version(),
                NO_ATTRIBUTES);

        // A link is a recorded fact (ADR-0008): neither the copy's going nor new rules dissolve it.
        assertThat(group(copy)).isEqualTo(group(original));
    }

    private PostingId record(BoardId board, String externalId, PostingDraft draft) {
        return postings.record(board, run, List.of(SeenPosting.read(externalId, draft, snapshot, READ)))
                .getFirst()
                .id();
    }

    private long group(PostingId posting) {
        return jdbc.sql("SELECT vacancy_group_id FROM radar.posting WHERE id = :id")
                .param("id", posting.value())
                .query(Long.class)
                .single();
    }

    private String key(PostingId posting) {
        return jdbc.sql("SELECT similarity_key FROM radar.posting WHERE id = :id")
                .param("id", posting.value())
                .query(String.class)
                .single();
    }

    private Map<String, Object> link(PostingId from, PostingId to) {
        String sql = """
                SELECT evidence->>'by' AS by, (evidence->>'normalisation_version')::int AS normalisation_version
                FROM radar.posting_link
                WHERE from_posting_id = :from AND to_posting_id = :to AND kind = 'cross_source'""";
        return jdbc.sql(sql)
                .param("from", from.value())
                .param("to", to.value())
                .query()
                .singleRow();
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }
}
