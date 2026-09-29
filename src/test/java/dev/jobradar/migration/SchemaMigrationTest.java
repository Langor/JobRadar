package dev.jobradar.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.fetch.FetchErrorKind;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Applies the migrations to a real Postgres through the application context, so this proves both that the
 * application starts and that the schema is the one data-model.md describes.
 */
@Testcontainers
@SpringBootTest
@Transactional
class SchemaMigrationTest {

    // The image compose.yaml runs, so the schema is tested against the database it meets locally.
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine");

    private static final OffsetDateTime NOON = OffsetDateTime.parse("2026-09-13T12:00:00Z");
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
        assertThat(jdbc.sql("SELECT table_name FROM information_schema.tables WHERE table_schema = 'harvest'")
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrder(
                        "source", "run", "fetch_attempt", "fetch_page", "snapshot", "robots_cache", "shedlock");
    }

    @Test
    void acceptsASnapshotAddressedByTheHashOfItsBody() throws NoSuchAlgorithmException {
        String hash =
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(BODY));

        assertThat(insertSnapshot(hash)).isEqualTo(1);
    }

    @Test
    void rejectsASnapshotWhoseHashIsNotTheHashOfItsBody() {
        assertThatThrownBy(() -> insertSnapshot("0".repeat(64))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void acceptsEveryErrorKindTheFetchContractCanReport() {
        long source = jdbc.sql("""
                        INSERT INTO harvest.source (key, host, base_url, politeness_delay_ms, max_concurrency, state)
                        VALUES ('test:example', 'boards.example.org', 'https://boards.example.org/', 1000, 1, 'active')
                        RETURNING id""").query(Long.class).single();

        for (FetchErrorKind kind : FetchErrorKind.values()) {
            // One run per kind, because an attempt is unique per run and source.
            long run = jdbc.sql("""
                            INSERT INTO harvest.run (trigger, started_at, status, correlation_id)
                            VALUES ('manual', :startedAt, 'running', gen_random_uuid())
                            RETURNING id""").param("startedAt", NOON).query(Long.class).single();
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
