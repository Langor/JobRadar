package dev.jobradar.radar.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportsTest {

    @Test
    void keepsTheLatestReportsAndNothingElseItDidNotWrite(@TempDir Path directory) throws IOException {
        for (String name : new String[] {
            "2026-09-30-1902-rebuild.md",
            "2026-10-01-0111-run-4.md",
            "2026-10-01-0111-run-4.html",
            "2026-10-01-0139-run-5.md",
            "2026-10-01-0139-run-5.html",
            "2026-10-02-2220-rebuild.md",
            "2026-10-02-2220-rebuild.html",
            "notes.md",
            "notes.html"
        }) {
            Files.writeString(directory.resolve(name), "report");
        }

        Reports.keepLatest(directory, 2);

        try (Stream<Path> left = Files.list(directory)) {
            assertThat(left.map(path -> path.getFileName().toString()))
                    .as("a report's two files go together")
                    .containsExactlyInAnyOrder(
                            "2026-10-01-0139-run-5.md",
                            "2026-10-01-0139-run-5.html",
                            "2026-10-02-2220-rebuild.md",
                            "2026-10-02-2220-rebuild.html",
                            "notes.md",
                            "notes.html");
        }
    }
}
