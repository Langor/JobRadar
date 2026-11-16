package dev.jobradar.radar.market;

import dev.jobradar.radar.interpretation.RuleSetVersionId;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * What a market slice asks of the search index: counts over the vacancies the gate counts, published within a
 * period. The index answers it; the slice knows nothing of the engine behind it, and the engine's package depends on
 * this one for the gate, not the other way round (ADR-0011 rule 5).
 */
public interface MarketIndex {

    /**
     * The gate's vacancies published within the period, and what they ask for.
     *
     * @param skills how many skills to return, the most asked first
     */
    Population population(Period period, int skills);

    /** How the gate's vacancies of the period stand under one profile's score. */
    Standing standing(Period period, RuleSetVersionId profile);

    /**
     * The moment the earliest vacancy of the index was first seen: where collection began. A vacancy published
     * before it is known only if it was still open then. Empty while the index holds nothing.
     */
    Optional<Instant> collectedSince();

    /** A period of publication dates, both days included. */
    record Period(LocalDate from, LocalDate to) {

        public Period {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            if (to.isBefore(from)) {
                throw new IllegalArgumentException(
                        "A period ends on or after the day it starts: " + from + " to " + to);
            }
        }

        /** The period of the same length that ends the day before this one starts. */
        public Period before() {
            long days = to.toEpochDay() - from.toEpochDay() + 1;
            return new Period(from.minusDays(days), from.minusDays(1));
        }
    }

    /**
     * The population of a slice: the denominator of every share in it.
     *
     * @param vacancies vacancies that pass the gate on what they state
     * @param employers distinct employers among them
     * @param onTrust vacancies that pass only because an attribute is unknown; stated beside the slice, not counted
     * @param undated counted vacancies that state no publication date and are placed by the day they were first seen
     * @param skills the skills asked for, the most asked first
     */
    record Population(long vacancies, long employers, long onTrust, long undated, List<Skill> skills) {

        public Population {
            skills = List.copyOf(skills);
        }
    }

    /** One skill in a population: in how many vacancies, and of how many employers. */
    record Skill(String key, long vacancies, long employers) {}

    /**
     * A population under one profile.
     *
     * @param scored vacancies the profile scored
     * @param excluded vacancies it excluded
     * @param median the middle total of the scored ones; empty when none was scored
     * @param from10 scored vacancies with a total of ten or more, and so on
     */
    record Standing(long scored, long excluded, OptionalDouble median, long from10, long from20, long from30) {}
}
