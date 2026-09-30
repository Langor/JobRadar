package dev.jobradar.radar.interpretation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CanonicalContentTest {

    record Rules(String name, List<String> ordered, Seniority level, String absent) {}

    @Test
    void identifiesTheSameRulesByTheSameHashWhateverTheOrderOfTheirKeys() {
        Map<String, Object> oneOrder = new LinkedHashMap<>();
        oneOrder.put("b", 2);
        oneOrder.put("a", Map.of("y", 1, "x", 2));
        Map<String, Object> anotherOrder = new LinkedHashMap<>();
        anotherOrder.put("a", Map.of("x", 2, "y", 1));
        anotherOrder.put("b", 2);

        assertThat(CanonicalContent.of(oneOrder)).isEqualTo(CanonicalContent.of(anotherOrder));
        assertThat(CanonicalContent.of(oneOrder).json()).isEqualTo("{\"a\":{\"x\":2,\"y\":1},\"b\":2}");
    }

    @Test
    void keepsTheOrderOfAListBecauseSomeListsAreOrderedByMeaning() {
        CanonicalContent forward = CanonicalContent.of(new Rules("r", List.of("first", "second"), null, null));
        CanonicalContent backward = CanonicalContent.of(new Rules("r", List.of("second", "first"), null, null));

        assertThat(forward.sha256()).isNotEqualTo(backward.sha256());
    }

    @Test
    void writesKeysInKebabCaseEnumsInLowerCaseAndLeavesAbsentFieldsOut() {
        record Named(String roleFamily, Seniority seniorityBelow, String missing) {}

        assertThat(CanonicalContent.of(new Named("backend", Seniority.MID, null))
                        .json())
                .isEqualTo("{\"role-family\":\"backend\",\"seniority-below\":\"mid\"}");
    }

    @Test
    void hashesTheCanonicalJsonWithSha256() {
        CanonicalContent content = CanonicalContent.of(Map.of("a", 1));

        assertThat(content.json()).isEqualTo("{\"a\":1}");
        // echo -n '{"a":1}' | sha256sum
        assertThat(content.sha256()).isEqualTo("015abd7f5cc57a2dd94b7590f04ad8084273905ee33ec5cebeae62276a97f862");
    }
}
