package dev.jobradar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class TableWritersTest {

    private static final Path SOURCES = Path.of("src", "main", "java");

    @Test
    void everyTableIsWrittenOnlyByItsOwner() throws IOException {
        List<String> violations = new ArrayList<>();
        List<String> writes = new ArrayList<>();
        for (Path file : javaFiles()) {
            String source = Files.readString(file);
            writes.addAll(TableWriters.writesIn(source));
            violations.addAll(TableWriters.violationsIn(file.getFileName().toString(), packageOf(file), source));
        }

        assertThat(writes)
                .as("tables the scan found written, so it cannot pass by finding nothing")
                .contains(
                        "insert harvest.snapshot",
                        "insert harvest.fetch_page",
                        "insert harvest.fetch_attempt",
                        "update harvest.fetch_attempt",
                        "update harvest.source");
        assertThat(violations).as("ADR-0023: one writing package per table").isEmpty();
    }

    @Test
    void reportsAWriteFromAnotherPackage() {
        assertThat(TableWriters.violationsIn("SnapshotCleaner.java", "harvest.run", """
                        DELETE FROM harvest.snapshot WHERE id = :id"""))
                .singleElement()
                .asString()
                .contains("harvest.snapshot is written by harvest.archive");
    }

    @Test
    void allowsAColumnUpdateFromThePackageThatComputesIt() {
        assertThat(TableWriters.violationsIn("PresenceProjection.java", "radar.presence", """
                        UPDATE radar.posting SET presence_state = 'gone', gone_at = :at WHERE id = :id"""))
                .isEmpty();
    }

    @Test
    void reportsAnInsertFromThePackageThatOnlyUpdatesColumns() {
        assertThat(TableWriters.violationsIn("PresenceProjection.java", "radar.presence", """
                        INSERT INTO radar.posting (board_id, external_id) VALUES (:board, :id)"""))
                .hasSize(1);
    }

    @Test
    void reportsATableWithNoWriter() {
        assertThat(TableWriters.violationsIn("Locks.java", "harvest.run", "DELETE FROM harvest.shedlock"))
                .singleElement()
                .asString()
                .contains("no writer");
    }

    @Test
    void anUpsertIsOneWriteOfItsTable() {
        String upsert = """
                INSERT INTO harvest.robots_cache (host) VALUES (:host)
                ON CONFLICT (host) DO UPDATE SET body = excluded.body""";

        assertThat(TableWriters.writesIn(upsert)).containsExactly("insert harvest.robots_cache");
    }

    @Test
    void reportsPersonalDataReadForAPublicOutput() {
        assertThat(TableWriters.violationsIn("IndexProjection.java", "radar.search", """
                        SELECT a.value FROM person.annotation a WHERE a.posting_id = :posting"""))
                .singleElement()
                .asString()
                .contains("personal data");
    }

    private static List<Path> javaFiles() throws IOException {
        try (Stream<Path> walk = Files.walk(SOURCES)) {
            return walk.filter(file -> file.toString().endsWith(".java")).toList();
        }
    }

    // dev/jobradar/harvest/fetch/X.java is harvest.fetch; the root package has no context of its own.
    private static String packageOf(Path file) {
        Path relative = SOURCES.resolve(Path.of("dev", "jobradar")).relativize(file.getParent());
        return relative.toString().replace(relative.getFileSystem().getSeparator(), ".");
    }
}
