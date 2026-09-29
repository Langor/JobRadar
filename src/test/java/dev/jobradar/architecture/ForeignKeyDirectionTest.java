package dev.jobradar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ForeignKeyDirectionTest {

    private static final Path MIGRATIONS = Path.of("src", "main", "resources", "db", "migration");

    @Test
    void theMigrationsKeepForeignKeysPointingTowardsHarvest() throws IOException {
        List<Path> migrations;
        try (Stream<Path> files = Files.list(MIGRATIONS)) {
            migrations = files.filter(file -> file.getFileName().toString().endsWith(".sql"))
                    .sorted()
                    .toList();
        }
        assertThat(migrations).as("migrations to check").isNotEmpty();

        List<String> violations = new ArrayList<>();
        for (Path migration : migrations) {
            violations.addAll(
                    ForeignKeyDirection.violationsIn(migration.getFileName().toString(), Files.readString(migration)));
        }

        assertThat(violations).as("ADR-0011 rule 2").isEmpty();
    }

    @Test
    void reportsTheArchiveReferencingTheMarket() {
        assertThat(violationsIn(
                        "create table harvest.fetch_attempt (posting_id bigint references radar.posting (id));"))
                .singleElement()
                .asString()
                .contains("harvest.fetch_attempt references radar.posting");
    }

    @Test
    void reportsTheMarketReferencingPersonalData() {
        assertThat(violationsIn("CREATE TABLE radar.score (person_id bigint REFERENCES person.person (id));"))
                .hasSize(1);
    }

    @Test
    void allowsPersonalDataToReferenceTheMarketAndTheArchive() {
        assertThat(violationsIn("""
                        CREATE TABLE person.annotation (
                            posting_id  bigint NOT NULL REFERENCES radar.posting (id),
                            snapshot_id bigint REFERENCES harvest.snapshot (id)
                        );""")).isEmpty();
    }

    @Test
    void reportsAReferenceWithoutASchema() {
        assertThat(violationsIn("create table radar.posting (board_id bigint references board (id));"))
                .singleElement()
                .asString()
                .contains("without a schema");
    }

    @Test
    void reportsATableWithoutASchema() {
        assertThat(violationsIn("create table posting (id bigint);"))
                .singleElement()
                .asString()
                .contains("not in the harvest, radar or person schema");
    }

    @Test
    void checksForeignKeysAddedLater() {
        String addedLater = """
                ALTER TABLE harvest.snapshot
                    ADD CONSTRAINT snapshot_posting_fk
                    FOREIGN KEY (posting_id) REFERENCES radar.posting (id);""";

        assertThat(violationsIn(addedLater)).hasSize(1);
    }

    @Test
    void ignoresReferencesInComments() {
        assertThat(violationsIn("""
                        -- harvest never references radar.posting
                        /* not even here: REFERENCES radar.posting */
                        CREATE TABLE harvest.run (id bigint);""")).isEmpty();
    }

    private static List<String> violationsIn(String sql) {
        return ForeignKeyDirection.violationsIn("V0__example.sql", sql);
    }
}
