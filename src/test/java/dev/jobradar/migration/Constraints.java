package dev.jobradar.migration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.radar.interpretation.EmploymentType;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RoleStack;
import dev.jobradar.radar.interpretation.Seniority;
import dev.jobradar.radar.interpretation.WorkArrangement;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.dao.DataIntegrityViolationException;

/** Shared expectations of the schema tests. */
final class Constraints {

    /**
     * The closed vocabularies of ADR-0018, each with unknown (invariant 4), taken from the enums that mirror
     * them. radar.attribute and person.annotation must accept exactly these, so both tests insert from this one
     * list, and an enum constant the schema does not know fails both.
     */
    static final Map<String, List<String>> CLOSED_VOCABULARIES = Map.of(
            "seniority", valuesOf(Seniority.values()),
            "employment_type", valuesOf(EmploymentType.values()),
            "work_arrangement", valuesOf(WorkArrangement.values()),
            "role_family", valuesOf(RoleFamily.values()),
            "role_stack", valuesOf(RoleStack.values()));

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

    private static List<String> valuesOf(Enum<?>[] constants) {
        return Arrays.stream(constants)
                .map(constant -> constant.name().toLowerCase(Locale.ROOT))
                .toList();
    }
}
