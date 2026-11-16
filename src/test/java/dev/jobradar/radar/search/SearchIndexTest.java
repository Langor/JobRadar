package dev.jobradar.radar.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import dev.jobradar.migration.MarketRows;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RoleStack;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.Seniority;
import dev.jobradar.radar.market.MarketGate;
import dev.jobradar.radar.market.MarketIndex;
import dev.jobradar.radar.report.Catalogue;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.SearchEngine;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * The index written from Postgres and read back by a search, against a real engine. The rows are the test's own and
 * roll back; the index is written whole by every pass, so what an earlier test left in it is gone after the first.
 */
@DatabaseTest
@Transactional
class SearchIndexTest {

    private static final MarketGate GATE = new MarketGate(
            "romania-jvm",
            List.of("RO"),
            List.of("RO"),
            List.of(RoleFamily.BACKEND, RoleFamily.FULLSTACK),
            List.of(RoleStack.JVM),
            List.of(Seniority.MID, Seniority.SENIOR, Seniority.LEAD),
            List.of("en", "ru"));

    @Autowired
    private Catalogue catalogue;

    @Autowired
    private JdbcClient jdbc;

    private MarketRows rows;
    private SearchIndex index;
    private VacancySearch search;
    private RuleSetVersionId dictionary;
    private RuleSetVersionId attributes;
    private RuleSetVersionId profile;
    private RuleSetVersionId gateVersion;
    // A word no other vacancy holds, so a search for it finds this test's vacancies and nothing else.
    private String mark;

    @BeforeEach
    void engine() {
        rows = new MarketRows(jdbc);
        index = new SearchIndex(SearchEngine.client(), catalogue);
        search = new VacancySearch(SearchEngine.client());
        dictionary = new RuleSetVersionId(rows.ruleSet("dictionary"));
        attributes = new RuleSetVersionId(rows.ruleSet("attribute_precedence"));
        profile = new RuleSetVersionId(rows.ruleSet("scoring_profile"));
        gateVersion = new RuleSetVersionId(rows.ruleSet("market_gate"));
        mark = "zq" + UUID.randomUUID().toString().replace("-", "");
    }

    @Test
    void aVacancyIsOneDocumentFoundByItsWordsAndNarrowedByWhatItIs() {
        vacancy("Senior Java Developer " + mark, "We build payment services with Kafka streams.", "jvm", 36);
        vacancy("Senior Python Developer " + mark, "We build data pipelines with Airflow.", "python", 4);

        index.fill(dictionary, attributes, GATE, gateVersion);

        VacancySearch.Results both = search.search(words(mark));
        VacancySearch.Results byDescription = search.search(words(mark + " kafka"));
        VacancySearch.Results stemmed = search.search(words(mark + " developers pipeline"));
        VacancySearch.Results byStack = search.search(query(mark, Map.of("role_stack", "jvm"), false, false, 0));
        VacancySearch.Results inMarket = search.search(query(mark, Map.of(), false, true, 0));
        VacancySearch.Results scoredHigh = search.search(query(mark, Map.of(), false, false, 20));

        assertThat(both.total()).isEqualTo(2);
        assertThat(byDescription.vacancies())
                .extracting(VacancySearch.Found::title)
                .containsExactly("Senior Java Developer " + mark);
        assertThat(byDescription.vacancies().getFirst().fragments())
                .as("the passage the word was found in, with the engine's emphasis")
                .anyMatch(passage -> passage.contains("<em>Kafka</em>"));
        assertThat(stemmed.vacancies())
                .as("a plural finds the singular, in the title and in the description")
                .extracting(VacancySearch.Found::roleStack)
                .containsExactly("python");
        assertThat(byStack.vacancies())
                .extracting(VacancySearch.Found::roleStack)
                .containsExactly("jvm");
        assertThat(inMarket.vacancies())
                .as("the gate counts the JVM vacancy and fails the Python one")
                .extracting(VacancySearch.Found::roleStack)
                .containsExactly("jvm");
        VacancySearch.Found found = scoredHigh.vacancies().getFirst();
        assertThat(scoredHigh.total()).isEqualTo(1);
        assertThat(found.scores()).containsEntry(profile.value(), 36);
        assertThat(found.skills()).containsExactly("java");
        assertThat(found.cities()).isEmpty();
        assertThat(found.countries()).containsExactly("RO");
        assertThat(found.published()).isEqualTo(LocalDate.parse("2026-09-10"));
        assertThat(found.publishedEstimated()).isFalse();
        assertThat(found.employer()).contains("Example");
    }

    @Test
    void aVacancyThatWentIsFoundOnlyWhenAskedFor() {
        long posting = vacancy("Kotlin Engineer " + mark, "Ktor and coroutines.", "jvm", 30);
        jdbc.sql("UPDATE radar.posting SET presence_state = 'gone', gone_at = :at, missing_streak = 3 WHERE id = :id")
                .param("at", OffsetDateTime.parse("2026-10-01T09:00:00Z"))
                .param("id", posting)
                .update();

        index.fill(dictionary, attributes, GATE, gateVersion);

        assertThat(search.search(words(mark)).total()).isZero();
        VacancySearch.Results goneToo = search.search(query(mark, Map.of(), true, false, 0));
        assertThat(goneToo.vacancies()).extracting(VacancySearch.Found::active).containsExactly(false);
    }

    @Test
    void aPassRemovesTheDocumentOfAVacancyThatIsNoMore() {
        long posting = vacancy("Scala Engineer " + mark, "Akka and Cats.", "jvm", 30);
        index.fill(dictionary, attributes, GATE, gateVersion);
        assertThat(search.search(words(mark)).total()).isEqualTo(1);

        // Linking moved its only posting to another group: the group, and so the vacancy, is no more.
        long other = vacancy("Scala Engineer", "Akka and Cats, described at greater length.", "jvm", 30);
        jdbc.sql("""
                        UPDATE radar.posting SET vacancy_group_id =
                            (SELECT vacancy_group_id FROM radar.posting WHERE id = :other)
                        WHERE id = :posting""").param("other", other).param("posting", posting).update();
        index.fill(dictionary, attributes, GATE, gateVersion);

        assertThat(search.search(query(mark, Map.of(), true, false, 0)).total())
                .as("the better described posting leads the group, and the marked title is no vacancy's")
                .isZero();
    }

    @Test
    void aVacancyThatStatesNoDateIsPlacedByTheDayItWasFirstSeen() {
        long posting = vacancy("Java Engineer " + mark, "Spring.", "jvm", 30);
        jdbc.sql("UPDATE radar.posting_content SET published_at = NULL, published_at_provenance = NULL"
                        + " WHERE posting_id = :id")
                .param("id", posting)
                .update();

        index.fill(dictionary, attributes, GATE, gateVersion);

        VacancySearch.Found found = search.search(words(mark)).vacancies().getFirst();
        assertThat(found.publishedEstimated()).isTrue();
        assertThat(found.published()).isEqualTo(MarketRows.NOON.toLocalDate());
    }

    @Test
    void anEngineThatDoesNotAnswerIsSaidSoAndNothingElseFails() {
        // Nothing listens on this port of the loopback interface.
        ElasticsearchClient nowhere = ElasticsearchClient.of(transport -> transport.host("http://127.0.0.1:9"));

        assertThatThrownBy(() -> new SearchIndex(nowhere, catalogue).fill(dictionary, attributes, GATE, gateVersion))
                .isInstanceOf(SearchUnavailable.class)
                .hasMessageStartingWith("The search index could not be written");
        assertThatThrownBy(() -> new VacancySearch(nowhere).search(words(mark))).isInstanceOf(SearchUnavailable.class);
    }

    @Test
    void countsTheVacanciesTheGateIsCertainOfAndStatesTheOnesItPassedOnTrust() {
        vacancy("Senior Java Developer " + mark, "Kafka.", "jvm", 36);
        vacancy("Software Engineer " + mark, "Nothing says which stack.", "unknown", 12);
        vacancy("Senior Python Developer " + mark, "Airflow.", "python", 4);
        index.fill(dictionary, attributes, GATE, gateVersion);
        IndexCounts counts = new IndexCounts(SearchEngine.client());
        MarketIndex.Period september =
                new MarketIndex.Period(LocalDate.parse("2026-09-01"), LocalDate.parse("2026-09-30"));

        MarketIndex.Population population = counts.population(september, 10);
        MarketIndex.Standing standing = counts.standing(september, profile);

        assertThat(population.vacancies())
                .as("the JVM vacancy; the Python one fails the gate")
                .isEqualTo(1);
        assertThat(population.onTrust())
                .as("the one with no stack passes, and is stated beside the count, not in it")
                .isEqualTo(1);
        assertThat(population.employers()).isEqualTo(1);
        assertThat(population.undated()).isZero();
        assertThat(population.skills()).containsExactly(new MarketIndex.Skill("java", 1, 1));
        assertThat(standing.scored()).isEqualTo(1);
        assertThat(standing.excluded()).isZero();
        assertThat(standing.median()).hasValue(36.0);
        assertThat(List.of(standing.from10(), standing.from20(), standing.from30()))
                .containsExactly(1L, 1L, 1L);
        assertThat(counts.population(september.before(), 10).vacancies())
                .as("published on 10 September, so not in the thirty days before the month")
                .isZero();
        assertThat(counts.standing(september.before(), profile).median()).isEmpty();
        assertThat(counts.collectedSince())
                .as("the day the earliest vacancy of the index was first seen")
                .hasValueSatisfying(
                        first -> assertThat(first.atOffset(ZoneOffset.UTC).toLocalDate())
                                .isEqualTo(MarketRows.NOON.toLocalDate()));
    }

    private VacancySearch.Query words(String text) {
        return query(text, Map.of(), false, false, 0);
    }

    private VacancySearch.Query query(
            String text, Map<String, String> terms, boolean goneToo, boolean inMarket, int scoreFrom) {
        return new VacancySearch.Query(
                text,
                terms,
                goneToo,
                inMarket,
                Optional.empty(),
                scoreFrom > 0 ? Optional.of(profile) : Optional.empty(),
                scoreFrom > 0 ? OptionalInt.of(scoreFrom) : OptionalInt.empty(),
                10);
    }

    /** A posting of a company's board in Romania with its content, attributes, one skill and a score; its id. */
    private long vacancy(String title, String description, String stack, int total) {
        MarketRows.Market market = rows.market();
        jdbc.sql("""
                        UPDATE radar.posting_content
                        SET title = :title, description = :description, published_at = :published,
                            published_at_provenance = 'provider_field'
                        WHERE id = :content""")
                .param("title", title)
                .param("description", description)
                .param("published", OffsetDateTime.parse("2026-09-10T00:00:00Z"))
                .param("content", market.content())
                .update();
        Map<String, String> derived = Map.of(
                "country", "RO",
                "work_arrangement", "hybrid",
                "role_family", "backend",
                "role_stack", stack,
                "seniority", "senior",
                "language_requirement", "en");
        String attribute = """
                INSERT INTO radar.attribute (posting_content_id, attribute, value, provenance, confidence, evidence,
                                             rules_version_id, is_effective)
                VALUES (:content, :attribute, :value, 'text_inference', 'high', '{}', :version, true)""";
        derived.forEach((name, value) -> jdbc.sql(attribute)
                .param("content", market.content())
                .param("attribute", name)
                .param("value", value)
                .param("version", attributes.value())
                .update());
        String mention = """
                INSERT INTO radar.skill_mention (posting_content_id, dictionary_version_id, skill_key, matched_alias,
                                                 in_title)
                VALUES (:content, :dictionary, 'java', 'Java', true)""";
        jdbc.sql(mention)
                .param("content", market.content())
                .param("dictionary", dictionary.value())
                .update();
        String score = """
                INSERT INTO radar.score (posting_content_id, profile_version_id, dictionary_version_id,
                                         attributes_version_id, outcome, total, computed_at)
                VALUES (:content, :profile, :dictionary, :attributes, 'scored', :total, :at)""";
        jdbc.sql(score)
                .param("content", market.content())
                .param("profile", profile.value())
                .param("dictionary", dictionary.value())
                .param("attributes", attributes.value())
                .param("total", total)
                .param("at", MarketRows.NOON)
                .update();
        return market.posting();
    }
}
