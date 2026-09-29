package dev.jobradar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Pins the package tree to docs/design/modules.md. A new context-level package is a design change and belongs
 * in that document first. This is also what lets the architecture rules accept packages that are still empty
 * without accepting misspelled ones.
 */
class PackageLayoutTest {

    private static final Path ROOT = Path.of("src", "main", "java", "dev", "jobradar");

    @Test
    void theRootHoldsTheTwoContexts() throws IOException {
        assertThat(subpackagesOf(ROOT)).containsExactlyInAnyOrder("harvest", "radar");
    }

    @Test
    void harvestingHasTheDocumentedPackages() throws IOException {
        assertThat(subpackagesOf(ROOT.resolve("harvest")))
                .as("harvest packages in docs/design/modules.md")
                .containsExactlyInAnyOrder("source", "robots", "fetch", "hostlimit", "archive", "run");
    }

    @Test
    void theDomainHasTheDocumentedPackages() throws IOException {
        assertThat(subpackagesOf(ROOT.resolve("radar")))
                .as("radar packages in docs/design/modules.md")
                .containsExactlyInAnyOrder(
                        "company",
                        "discovery",
                        "adapter",
                        "posting",
                        "presence",
                        "interpretation",
                        "scoring",
                        "market",
                        "search",
                        "report",
                        "notify",
                        "person",
                        "scan",
                        "web");
    }

    private static List<String> subpackagesOf(Path directory) throws IOException {
        try (Stream<Path> children = Files.list(directory)) {
            return children.filter(Files::isDirectory)
                    .map(child -> child.getFileName().toString())
                    .toList();
        }
    }
}
