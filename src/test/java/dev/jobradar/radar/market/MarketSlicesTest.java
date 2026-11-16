package dev.jobradar.radar.market;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.migration.MarketRows;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.testing.DatabaseTest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@DatabaseTest
@Transactional
class MarketSlicesTest {

    private static final MarketIndex.Period NOVEMBER =
            new MarketIndex.Period(LocalDate.parse("2026-10-13"), LocalDate.parse("2026-11-11"));
    private static final RuleSetVersionId ANY = new RuleSetVersionId(1);
    // Collection began before the period before November did, so that period was collected whole.
    private static final Optional<LocalDate> COLLECTED = Optional.of(LocalDate.parse("2026-08-01"));

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private Clock clock;

    @Test
    void aShareIsOfTheVacanciesCountedAndOfTheirEmployers() {
        MarketIndex.Population now =
                population(40, 20, new MarketIndex.Skill("java", 40, 20), new MarketIndex.Skill("gcp", 14, 2));
        MarketIndex.Population before = population(50, 25, new MarketIndex.Skill("java", 50, 25));

        MarketSlices.Slice slice = MarketSlices.slice(NOVEMBER, now, before, COLLECTED, ANY, ANY);

        MarketSlices.Row gcp = slice.rows().get(1);
        assertThat(gcp.vacancyShare()).isEqualTo(35.0);
        // The divergence ADR-0017 keeps both metrics for: a third of the vacancies, a tenth of the employers.
        assertThat(gcp.employerShare()).isEqualTo(10.0);
        assertThat(gcp.change()).hasValue(35.0);
        assertThat(gcp.noise()).isFalse();
        assertThat(slice.rows().getFirst().change()).hasValue(0.0);
        assertThat(slice.rows().getFirst().noise()).isTrue();
        assertThat(slice.vacanciesBefore()).isEqualTo(50);
    }

    @Test
    void aChangeBelowFivePointsIsNoiseAndFromFiveItIsNot() {
        MarketIndex.Population now =
                population(100, 50, new MarketIndex.Skill("kafka", 34, 20), new MarketIndex.Skill("maven", 25, 20));
        MarketIndex.Population before =
                population(100, 50, new MarketIndex.Skill("kafka", 30, 20), new MarketIndex.Skill("maven", 30, 20));

        List<MarketSlices.Row> rows =
                MarketSlices.slice(NOVEMBER, now, before, COLLECTED, ANY, ANY).rows();

        assertThat(rows.get(0).noise()).as("four points").isTrue();
        assertThat(rows.get(1).change()).hasValue(-5.0);
        assertThat(rows.get(1).noise()).as("five points").isFalse();
    }

    @Test
    void comparesNothingWhereEitherPeriodIsTooSmall() {
        MarketIndex.Population now = population(40, 20, new MarketIndex.Skill("java", 40, 20));
        MarketIndex.Population few = population(19, 10, new MarketIndex.Skill("java", 19, 10));

        assertThat(MarketSlices.slice(NOVEMBER, now, few, COLLECTED, ANY, ANY)
                        .rows()
                        .getFirst()
                        .change())
                .isEqualTo(OptionalDouble.empty());
        assertThat(MarketSlices.slice(NOVEMBER, few, now, COLLECTED, ANY, ANY)
                        .rows()
                        .getFirst()
                        .change())
                .isEqualTo(OptionalDouble.empty());
    }

    @Test
    void comparesNothingWithAPeriodThatStartsBeforeCollectionDid() {
        MarketIndex.Population now = population(58, 38, new MarketIndex.Skill("ci-cd", 44, 26));
        MarketIndex.Population before = population(108, 50, new MarketIndex.Skill("ci-cd", 59, 30));
        // The period before November starts on 13 September; the first run was on the 30th. Of its first seventeen
        // days it holds only the vacancies still open then: more of them, and other ones, than a day's flow.
        Optional<LocalDate> firstRun = Optional.of(LocalDate.parse("2026-09-30"));

        MarketSlices.Slice early = MarketSlices.slice(NOVEMBER, now, before, firstRun, ANY, ANY);
        MarketSlices.Slice whole =
                MarketSlices.slice(NOVEMBER, now, before, Optional.of(LocalDate.parse("2026-09-13")), ANY, ANY);

        assertThat(early.rows().getFirst().change()).isEmpty();
        assertThat(early.beforeCollection()).contains(LocalDate.parse("2026-09-30"));
        assertThat(early.comparedFrom())
                .as("the first day whose sixty days all lie within collection")
                .contains(LocalDate.parse("2026-11-28"));
        assertThat(whole.rows().getFirst().change()).isPresent();
        assertThat(whole.beforeCollection()).isEmpty();
        assertThat(whole.comparedFrom()).isEmpty();
    }

    @Test
    void aFlowAsksForThePeriodAndTheOneBeforeItAndIsSavedWithItsVersions() {
        MarketRows rows = new MarketRows(jdbc);
        RuleSetVersionId gate = new RuleSetVersionId(rows.ruleSet("market_gate"));
        RuleSetVersionId dictionary = new RuleSetVersionId(rows.ruleSet("dictionary"));
        Map<MarketIndex.Period, MarketIndex.Population> answers = Map.of(
                NOVEMBER,
                population(40, 20, new MarketIndex.Skill("java", 40, 20)),
                NOVEMBER.before(),
                population(50, 25, new MarketIndex.Skill("java", 50, 25)));
        MarketIndex index = new MarketIndex() {
            @Override
            public Population population(Period period, int skills) {
                return answers.get(period);
            }

            @Override
            public Standing standing(Period period, RuleSetVersionId profile) {
                throw new UnsupportedOperationException("a slice asks for no profile");
            }

            @Override
            public Optional<Instant> collectedSince() {
                throw new UnsupportedOperationException("a slice is told where collection began");
            }
        };

        MarketSlices.Slice slice = new MarketSlices(index, jdbc, json, clock)
                .flow(LocalDate.parse("2026-11-11"), 30, COLLECTED, gate, dictionary);

        assertThat(slice.period()).isEqualTo(NOVEMBER);
        assertThat(NOVEMBER.before())
                .isEqualTo(new MarketIndex.Period(LocalDate.parse("2026-09-13"), LocalDate.parse("2026-10-12")));
        String saved = jdbc.sql("""
                        SELECT mode || ' ' || period_from || ' ' || period_to || ' ' || (result ->> 'vacancies')
                               || ' ' || (result ->> 'vacancies_before') || ' ' || (result -> 'skills' -> 0 ->> 'skill')
                        FROM radar.market_snapshot
                        WHERE gate_version_id = :gate AND dictionary_version_id = :dictionary""")
                .param("gate", gate.value())
                .param("dictionary", dictionary.value())
                .query(String.class)
                .single();
        assertThat(saved).isEqualTo("flow 2026-10-13 2026-11-11 40 50 java");
    }

    private static MarketIndex.Population population(long vacancies, long employers, MarketIndex.Skill... skills) {
        return new MarketIndex.Population(vacancies, employers, 0, 0, List.of(skills));
    }
}
