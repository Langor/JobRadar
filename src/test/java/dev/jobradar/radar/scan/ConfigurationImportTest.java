package dev.jobradar.radar.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.testing.DatabaseTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The configuration import end to end, on the committed examples: they must import, so they cannot silently fall
 * behind the formats they illustrate.
 */
@DatabaseTest
@Transactional
class ConfigurationImportTest {

    @TempDir
    private Path directory;

    @Autowired
    private ConfigurationImport configurationImport;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void examples() throws IOException {
        Files.copy(Path.of("companies.example.yml"), directory.resolve("companies.yml"));
        Files.copy(Path.of("scoring-profile.example.yml"), directory.resolve("scoring-profile.yml"));
        Files.copy(Path.of("intents.example.yml"), directory.resolve("intents.yml"));
    }

    @Test
    void importsTheCommittedRuleFilesAndExamples() {
        ConfigurationImport.Report report = configurationImport.importFrom(directory);

        // Registered, new or not: a rule set is found again by the hash of its content, and a test that fetches
        // cannot roll back, so one that ran before this may have registered the same committed files. Asking for
        // "created" made this test pass or fail by the order the runner picked the classes in.
        assertThat(kindOf(report.dictionary())).isEqualTo("dictionary");
        assertThat(kindOf(report.marketGate())).isEqualTo("market_gate");
        assertThat(report.profiles()).containsOnlyKeys("city-hybrid", "remote-europe");
        assertThat(report.companies().companies().inserted()).isEqualTo(6);
        assertThat(report.companies().boards().inserted()).isEqualTo(6);
        assertThat(report.companies().sources().inserted()).isEqualTo(8);
        assertThat(report.intents().inserted()).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM radar.board WHERE company_id IS NULL"))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM radar.board WHERE excluded_paths = ARRAY['/en/professions/']"))
                .as("the paths a sitemap board excludes, as the example writes them")
                .isEqualTo(1);
    }

    @Test
    void changesNothingWhenTheSameConfigurationIsImportedAgain() {
        configurationImport.importFrom(directory);

        ConfigurationImport.Report again = configurationImport.importFrom(directory);

        assertThat(again.changedNothing()).isTrue();
        assertThat(again.lines()).anyMatch(line -> line.startsWith("Skill dictionary: unchanged"));
    }

    @Test
    void registersNoNewVersionForAProfileWrittenDifferently() throws IOException {
        ConfigurationImport.Report first = configurationImport.importFrom(directory);
        // The same profiles as flow-style JSON, which is YAML too, with the lists of one profile reversed.
        JsonNode tree = new YAMLMapper()
                .readTree(directory.resolve("scoring-profile.yml").toFile());
        List<JsonNode> skills = List.copyOf(
                tree.get("profiles").get(0).get("core").get("skills").values());
        var reversed = ((tools.jackson.databind.node.ArrayNode)
                tree.get("profiles").get(0).get("core").get("skills"));
        reversed.removeAll();
        skills.reversed().forEach(reversed::add);
        Files.writeString(
                directory.resolve("scoring-profile.yml"),
                new JsonMapper().writeValueAsString(tree),
                StandardCharsets.UTF_8);

        ConfigurationImport.Report second = configurationImport.importFrom(directory);

        assertThat(second.profiles().get("city-hybrid").version())
                .isEqualTo(first.profiles().get("city-hybrid").version());
        assertThat(second.profiles().get("city-hybrid").created()).isFalse();
    }

    @Test
    void stopsWithEveryProblemFoundAndWritesNothing() throws IOException {
        replace("companies.yml", "    sector: bank\n", "    sector: bank\n    sectors: [typo]\n");
        replace(
                "scoring-profile.yml",
                "      points: 2\n      skills: [java, spring-boot",
                "      points: 0\n      skills: [java, spring-boot");
        long companiesBefore = count("SELECT count(*) FROM radar.company");

        assertThatThrownBy(() -> configurationImport.importFrom(directory))
                .isInstanceOf(InvalidConfigurationException.class)
                .satisfies(e -> assertThat(((InvalidConfigurationException) e).problems())
                        .hasSize(2)
                        .anySatisfy(problem -> assertThat(problem)
                                .startsWith("companies.yml, line ")
                                .contains("at companies[0]")
                                .contains("sectors"))
                        .anySatisfy(problem -> assertThat(problem)
                                .startsWith("scoring-profile.yml, line ")
                                .contains("Core points must be positive, was 0")));
        assertThat(count("SELECT count(*) FROM radar.company")).isEqualTo(companiesBefore);
    }

    @Test
    void namesTheEntryARecordRefusedInItsOwnWords() throws IOException {
        replace("companies.yml", "        slug: uipath                 # from a pointer", "        # from a pointer");

        assertThatThrownBy(() -> configurationImport.importFrom(directory))
                .isInstanceOf(InvalidConfigurationException.class)
                .hasMessageContaining("companies.yml, line ")
                .hasMessageContaining("at companies[1].boards[0]")
                .hasMessageContaining("Board ashby:uipath is a feed and must name its provider and slug");
    }

    @Test
    void checksTheFilesAgainstEachOtherBeforeWriting() throws IOException {
        replace("intents.yml", "    profile: remote-europe\n", "    profile: remote-anywhere\n");

        assertThatThrownBy(() -> configurationImport.importFrom(directory))
                .hasMessageContaining("intents.yml: intent remote-europe ranks by profile remote-anywhere");
    }

    @Test
    void saysWhereToStartWhenAFileIsMissing() throws IOException {
        Files.delete(directory.resolve("intents.yml"));

        assertThatThrownBy(() -> configurationImport.importFrom(directory))
                .hasMessageContaining("intents.yml does not exist; start from intents.example.yml");
    }

    @Test
    void stopsTheStartOnAnInvalidConfiguration() throws IOException {
        replace("companies.yml", "    country: RO\n", "    country: Romania\n");
        ConfigurationStartup startup = new ConfigurationStartup(
                configurationImport, new ConfigurationImportProperties(directory.toString(), true));

        assertThatThrownBy(() -> startup.run(new DefaultApplicationArguments()))
                .isInstanceOf(InvalidConfigurationException.class)
                .hasMessageContaining("ISO 3166 alpha-2");
    }

    @Test
    void leavesTheDatabaseAloneWhenTheImportIsSwitchedOff() {
        long before = count("SELECT count(*) FROM radar.company");
        ConfigurationStartup startup = new ConfigurationStartup(
                configurationImport, new ConfigurationImportProperties(directory.toString(), false));

        startup.run(new DefaultApplicationArguments());

        assertThat(count("SELECT count(*) FROM radar.company")).isEqualTo(before);
    }

    private void replace(String file, String from, String to) throws IOException {
        Path path = directory.resolve(file);
        String text = Files.readString(path, StandardCharsets.UTF_8);
        assertThat(text).as(file + " contains the text to replace").contains(from);
        Files.writeString(
                path,
                text.replaceFirst(java.util.regex.Pattern.quote(from), java.util.regex.Matcher.quoteReplacement(to)),
                StandardCharsets.UTF_8);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private String kindOf(RuleSets.Registration registration) {
        return jdbc.sql("SELECT kind FROM radar.rule_set_version WHERE id = :id")
                .param("id", registration.version().value())
                .query(String.class)
                .single();
    }
}
