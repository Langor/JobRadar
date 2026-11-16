package dev.jobradar.radar.market;

import dev.jobradar.radar.interpretation.RuleSetVersionId;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Market slices: what the vacancies the gate counts ask for, as a share of vacancies and as a share of employers,
 * over the vacancies published within a period, beside the period before it (ADR-0017). Each slice computed is
 * saved with the versions of the gate and the dictionary it was computed under, since two slices compare only when
 * both match.
 */
@Component
public class MarketSlices {

    /** A difference below this many percentage points is noise at these sample sizes (ADR-0017 rule 3). */
    public static final double NOISE_POINTS = 5.0;

    // Below this a share moves by several points with one vacancy; the period before is then no ground to compare on.
    private static final long LEAST_TO_COMPARE = 20;
    // Every skill a period's vacancies name, so the period before can be looked up skill by skill.
    private static final int EVERY_SKILL = 500;

    private final MarketIndex index;
    private final JdbcClient jdbc;
    private final ObjectWriter json;
    private final Clock clock;

    public MarketSlices(MarketIndex index, JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.index = index;
        this.jdbc = jdbc;
        this.json = json.writer();
        this.clock = clock;
    }

    /**
     * The flow of the days up to and including the given one, computed and saved.
     *
     * @param collectedFrom the day collection began, when anything was collected
     * @param gate the version of the gate the index judged the vacancies with
     * @param dictionary the version of the dictionary their skills were found with
     */
    @Transactional
    public Slice flow(
            LocalDate to,
            int days,
            Optional<LocalDate> collectedFrom,
            RuleSetVersionId gate,
            RuleSetVersionId dictionary) {
        MarketIndex.Period period = new MarketIndex.Period(to.minusDays(days - 1L), to);
        MarketIndex.Population now = index.population(period, EVERY_SKILL);
        MarketIndex.Population before = index.population(period.before(), EVERY_SKILL);
        Slice slice = slice(period, now, before, collectedFrom, gate, dictionary);
        save(slice);
        return slice;
    }

    static Slice slice(
            MarketIndex.Period period,
            MarketIndex.Population now,
            MarketIndex.Population before,
            Optional<LocalDate> collectedFrom,
            RuleSetVersionId gate,
            RuleSetVersionId dictionary) {
        // A period that starts before collection did holds, of its first days, only the vacancies still open when
        // the first run came: another population than one collected day by day, and no ground to compare on
        // (ADR-0017 addendum of 2026-11-16).
        Optional<LocalDate> beforeCollection =
                collectedFrom.filter(first -> period.before().from().isBefore(first));
        boolean comparable = beforeCollection.isEmpty()
                && now.vacancies() >= LEAST_TO_COMPARE
                && before.vacancies() >= LEAST_TO_COMPARE;
        Map<String, Long> earlier = new HashMap<>();
        before.skills().forEach(skill -> earlier.put(skill.key(), skill.vacancies()));
        List<Row> rows = new ArrayList<>();
        for (MarketIndex.Skill skill : now.skills()) {
            double share = share(skill.vacancies(), now.vacancies());
            OptionalDouble change = comparable
                    ? OptionalDouble.of(share - share(earlier.getOrDefault(skill.key(), 0L), before.vacancies()))
                    : OptionalDouble.empty();
            rows.add(new Row(
                    skill.key(),
                    skill.vacancies(),
                    share,
                    skill.employers(),
                    share(skill.employers(), now.employers()),
                    change));
        }
        return new Slice(period, now, before.vacancies(), beforeCollection, rows, gate, dictionary);
    }

    private static double share(long part, long whole) {
        return whole == 0 ? 0.0 : 100.0 * part / whole;
    }

    private void save(Slice slice) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("vacancies", slice.population().vacancies());
        result.put("employers", slice.population().employers());
        result.put("on_trust", slice.population().onTrust());
        result.put("undated", slice.population().undated());
        result.put("vacancies_before", slice.vacanciesBefore());
        slice.beforeCollection().ifPresent(first -> result.put("collected_from", first.toString()));
        result.put("skills", slice.rows());
        String sql = """
                INSERT INTO radar.market_snapshot (filters, mode, period_from, period_to, gate_version_id,
                                                   dictionary_version_id, result, computed_at)
                VALUES (CAST(:filters AS jsonb), 'flow', :from, :to, :gate, :dictionary, CAST(:result AS jsonb),
                        :computedAt)""";
        jdbc.sql(sql)
                .param("filters", json.writeValueAsString(Map.of("gate", "certain")))
                .param("from", slice.period().from())
                .param("to", slice.period().to())
                .param("gate", slice.gate().value())
                .param("dictionary", slice.dictionary().value())
                .param("result", json.writeValueAsString(result))
                .param("computedAt", OffsetDateTime.now(clock))
                .update();
    }

    /**
     * A flow slice.
     *
     * @param population the vacancies counted and what they ask for
     * @param vacanciesBefore how many the gate counted in the period before
     * @param beforeCollection the day collection began, when the period before starts earlier than that and so is
     *     compared with nothing; empty when the period before was collected whole
     * @param rows a row per skill, the most asked first
     */
    public record Slice(
            MarketIndex.Period period,
            MarketIndex.Population population,
            long vacanciesBefore,
            Optional<LocalDate> beforeCollection,
            List<Row> rows,
            RuleSetVersionId gate,
            RuleSetVersionId dictionary) {

        public Slice {
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(population, "population");
            Objects.requireNonNull(beforeCollection, "beforeCollection");
            rows = List.copyOf(rows);
        }

        /** The first day whose slice of this length has a period before it that was collected whole. */
        public Optional<LocalDate> comparedFrom() {
            long days = period.to().toEpochDay() - period.from().toEpochDay() + 1;
            return beforeCollection.map(first -> first.plusDays(2 * days - 1));
        }
    }

    /**
     * One skill of a slice.
     *
     * @param vacancyShare the percentage of the counted vacancies that ask for it
     * @param employerShare the percentage of their employers that ask for it: far below the other, the demand is
     *     one large employer's rather than the market's
     * @param change percentage points gained on the period before; empty when the two cannot be compared
     */
    public record Row(
            String skill,
            long vacancies,
            double vacancyShare,
            long employers,
            double employerShare,
            OptionalDouble change) {

        /** Whether the change is within what these sample sizes produce by themselves. */
        public boolean noise() {
            return change.isPresent() && Math.abs(change.getAsDouble()) < NOISE_POINTS;
        }
    }
}
