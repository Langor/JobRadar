package dev.jobradar.migration;

import static dev.jobradar.migration.Constraints.assertViolates;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.fetch.FetchErrorKind;
import dev.jobradar.testing.DatabaseTest;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies the migrations to a real Postgres through the application context, so this proves both that the
 * application starts and that the schema is the one data-model.md describes. The constraints of radar and
 * person are tested in their own classes.
 */
@DatabaseTest
@Transactional
class SchemaMigrationTest {

    private static final OffsetDateTime NOON = MarketRows.NOON;
    private static final byte[] BODY = "{\"jobs\":[]}".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private JdbcClient jdbc;

    @Test
    void createsTheThreeSchemas() {
        String schemas = """
                SELECT schema_name FROM information_schema.schemata
                WHERE schema_name IN ('harvest', 'radar', 'person')""";

        assertThat(jdbc.sql(schemas).query(String.class).list())
                .containsExactlyInAnyOrder("harvest", "radar", "person");
    }

    @Test
    void createsTheHarvestTablesOfTheDataModel() {
        assertThat(tablesOf("harvest"))
                .containsExactlyInAnyOrder(
                        "source",
                        "run",
                        "fetch_attempt",
                        "fetch_page",
                        "snapshot",
                        "snapshot_dictionary",
                        "robots_cache",
                        "shedlock");
    }

    @Test
    void createsTheRadarTablesOfTheDataModel() {
        assertThat(tablesOf("radar"))
                .containsExactlyInAnyOrder(
                        "rule_set_version",
                        "company",
                        "board",
                        "board_scope",
                        "vacancy_group",
                        "posting",
                        "posting_link",
                        "posting_content",
                        "observation",
                        "presence_event",
                        "posting_check",
                        "attribute",
                        "skill_mention",
                        "score",
                        "score_term",
                        "posting_flag",
                        "market_snapshot",
                        "projection_state");
    }

    @Test
    void createsThePersonTablesOfTheDataModel() {
        assertThat(tablesOf("person"))
                .containsExactlyInAnyOrder(
                        "person",
                        "intent",
                        "intent_board",
                        "delivery_channel",
                        "subscription",
                        "notification",
                        "annotation");
    }

    @Test
    void acceptsASnapshotAddressedByTheHashOfItsBody() {
        assertThat(insertSnapshot(MarketRows.sha256(BODY))).isEqualTo(1);
    }

    @Test
    void rejectsASnapshotWhoseHashIsNotTheHashOfItsBody() {
        assertThatThrownBy(() -> insertSnapshot("0".repeat(64))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void acceptsEveryErrorKindTheFetchContractCanReport() {
        MarketRows rows = new MarketRows(jdbc);
        long source = rows.source();

        for (FetchErrorKind kind : FetchErrorKind.values()) {
            // One run per kind, because an attempt is unique per run and source.
            long run = rows.run();
            int inserted = jdbc.sql("""
                            INSERT INTO harvest.fetch_attempt (run_id, source_id, url, error_kind)
                            VALUES (:run, :source, 'https://boards.example.org/', :kind)""")
                    .param("run", run)
                    .param("source", source)
                    .param("kind", kind.name().toLowerCase(Locale.ROOT))
                    .update();

            assertThat(inserted).as(kind.name()).isEqualTo(1);
        }
    }

    @Test
    void acceptsTheCompletenessEachOutcomeAllows() {
        MarketRows rows = new MarketRows(jdbc);
        long source = rows.source();

        assertThat(insertAttempt(rows.run(), source, "'ok_full'", "'complete'")).isEqualTo(1);
        assertThat(insertAttempt(rows.run(), source, "'ok_partial'", "'partial_structural'"))
                .isEqualTo(1);
        // A 304 inherits the completeness of the snapshot it points at, whichever that was (ADR-0005).
        assertThat(insertAttempt(rows.run(), source, "'not_modified'", "'partial_truncated'"))
                .isEqualTo(1);
        assertThat(insertAttempt(rows.run(), source, "'not_modified'", "NULL")).isEqualTo(1);
        assertThat(insertAttempt(rows.run(), source, "'transient_error'", "NULL"))
                .isEqualTo(1);
    }

    @Test
    void refusesAFullListingThatIsNotComplete() {
        MarketRows rows = new MarketRows(jdbc);
        long source = rows.source();

        // Invariant 3: only a complete listing is evidence of absence.
        assertViolates(
                "fetch_attempt_completeness_fits_the_outcome",
                () -> insertAttempt(rows.run(), source, "'ok_full'", "'partial_truncated'"));
    }

    @Test
    void refusesAFullListingWithoutItsCompleteness() {
        MarketRows rows = new MarketRows(jdbc);
        long source = rows.source();

        assertViolates(
                "fetch_attempt_completeness_fits_the_outcome",
                () -> insertAttempt(rows.run(), source, "'ok_full'", "NULL"));
    }

    @Test
    void refusesCompletenessOnAFailedAttempt() {
        MarketRows rows = new MarketRows(jdbc);
        long source = rows.source();

        assertViolates(
                "fetch_attempt_completeness_fits_the_outcome",
                () -> insertAttempt(rows.run(), source, "'transient_error'", "'complete'"));
    }

    @Test
    void refusesRulesFromARobotsFileThatWasNotRead() {
        String sql = """
                INSERT INTO harvest.robots_cache (host, body, availability, fetched_at, expires_at)
                VALUES (:host, :body, :availability, :fetchedAt, :expiresAt)""";
        jdbc.sql(sql)
                .param("host", "boards.example.org")
                .param("body", "User-agent: *\nDisallow: /private")
                .param("availability", "available")
                .param("fetchedAt", NOON)
                .param("expiresAt", NOON.plusDays(1))
                .update();

        assertViolates(
                "robots_cache_rules_only_when_available",
                () -> jdbc.sql(sql)
                        .param("host", "careers.example.org")
                        .param("body", "User-agent: *\nDisallow: /")
                        .param("availability", "unreachable")
                        .param("fetchedAt", NOON)
                        .param("expiresAt", NOON.plusHours(1))
                        .update());
    }

    @Test
    void refusesACandidateSourceThatDoesNotSayWhyItWasLeftUnconnected() {
        String template = """
                INSERT INTO harvest.source (key, host, base_url, politeness_delay_ms, max_concurrency, state,
                                            candidate_verdict)
                VALUES (:key, 'jobs.example.org', 'https://jobs.example.org/', 1000, 1, 'candidate', %s)""";
        jdbc.sql(template.formatted("'robots.txt disallows the listing'"))
                .param("key", "test:explained")
                .update();

        assertViolates(
                "source_candidate_states_its_verdict",
                () -> jdbc.sql(template.formatted("NULL"))
                        .param("key", "test:unexplained")
                        .update());
    }

    private int insertAttempt(long run, long source, String outcome, String completeness) {
        String template = """
                INSERT INTO harvest.fetch_attempt (run_id, source_id, url, outcome, completeness)
                VALUES (:run, :source, 'https://boards.example.org/', %s, %s)""";
        return jdbc.sql(template.formatted(outcome, completeness))
                .param("run", run)
                .param("source", source)
                .update();
    }

    private List<String> tablesOf(String schema) {
        return jdbc.sql("SELECT table_name FROM information_schema.tables WHERE table_schema = :schema")
                .param("schema", schema)
                .query(String.class)
                .list();
    }

    private int insertSnapshot(String hash) {
        return jdbc.sql("""
                        INSERT INTO harvest.snapshot (body_sha256, body, byte_size, codec, created_at)
                        VALUES (:hash, :body, :size, 'identity', :createdAt)""")
                .param("hash", hash)
                .param("body", BODY)
                .param("size", BODY.length)
                .param("createdAt", NOON)
                .update();
    }
}
