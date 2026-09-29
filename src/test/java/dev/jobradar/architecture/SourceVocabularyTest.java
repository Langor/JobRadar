package dev.jobradar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The half of ADR-0011 rules 1 and 3 that ArchUnit cannot see: words in comments, string literals and
 * resources.
 */
class SourceVocabularyTest {

    private static final Path MAIN = Path.of("src", "main");
    private static final Path ADAPTERS = MAIN.resolve(Path.of("java", "dev", "jobradar", "radar", "adapter"));
    private static final Path HARVEST = MAIN.resolve(Path.of("java", "dev", "jobradar", "harvest"));

    @Test
    void providerNamesAppearOnlyInAdapters() throws IOException {
        assertThat(mentionsOf(Vocabulary.PROVIDERS, MAIN, file -> !file.startsWith(ADAPTERS)))
                .as("ADR-0011 rule 3: provider names live only in radar.adapter")
                .isEmpty();
    }

    @Test
    void harvestingUsesNoDomainWords() throws IOException {
        assertThat(mentionsOf(Vocabulary.DOMAIN_WORDS, HARVEST, file -> true))
                .as("ADR-0011 rule 1: the words vacancy, company and skill do not appear in harvest")
                .isEmpty();
    }

    private static List<String> mentionsOf(Vocabulary vocabulary, Path root, Predicate<Path> inScope)
            throws IOException {
        assertThat(root).isDirectory();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(Files::isRegularFile).filter(inScope).toList();
        }
        List<String> mentions = new ArrayList<>();
        for (Path file : files) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int index = 0; index < lines.size(); index++) {
                for (String word : vocabulary.findIn(lines.get(index))) {
                    mentions.add(file + ":" + (index + 1) + " " + word);
                }
            }
        }
        return mentions;
    }
}
