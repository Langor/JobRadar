package dev.jobradar.migration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.dao.DataIntegrityViolationException;

/** Shared expectations of the schema tests. */
final class Constraints {

    /**
     * The closed vocabularies of ADR-0018, each with unknown (invariant 4). radar.attribute and
     * person.annotation must accept exactly these, so both tests insert from this one list.
     */
    static final Map<String, List<String>> CLOSED_VOCABULARIES = Map.of(
            "seniority", List.of("intern", "junior", "mid", "senior", "lead", "principal", "unknown"),
            "employment_type", List.of("permanent", "fixed_term", "b2b", "internship", "unknown"),
            "work_arrangement", List.of("onsite", "hybrid", "remote", "unknown"));

    private Constraints() {}

    /**
     * Fails unless the statement is refused by the named constraint. Any refusal would not do: a row that
     * breaks a NOT NULL on the way would pass a test meant for a CHECK, and the CHECK would go untested.
     */
    static void assertViolates(String constraint, ThrowingCallable statement) {
        assertThatThrownBy(statement)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }
}
