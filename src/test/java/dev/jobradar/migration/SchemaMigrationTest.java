package dev.jobradar.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.fetch.FetchErrorKind;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies the migrations to a real Postgres through the application context, so this proves both that the
 * application starts and that the schema is the one data-model.md describes. The constraints of radar and
 * person are tested in their own classes.
 */
@SpringBootTest
@Import(TestDatabase.class)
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
                        "source", "run", "fetch_attempt", "fetch_page", "snapshot", "robots_cache", "shedlock");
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

    private List<String> tablesOf(String schema) {
        return jdbc.sql("SELECT table_name FROM information_schema.tables WHERE table_schema = :schema")
                .param("schema", schema)
                .query(String.class)
                .list();
    }

    private int insertSnapshot(String hash) {
        return jdbc.sql("""
                        INSERT INTO harvest.snapshot (body_sha256, body, byte_size, created_at)
                        VALUES (:hash, :body, :size, :createdAt)""")
                .param("hash", hash)
                .param("body", BODY)
                .param("size", BODY.length)
                .param("createdAt", NOON)
                .update();
    }
}
