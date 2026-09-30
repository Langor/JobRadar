package dev.jobradar.radar.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RoleStack;
import dev.jobradar.radar.interpretation.Seniority;
import java.util.List;
import org.junit.jupiter.api.Test;

class MarketGateTest {

    @Test
    void keepsItsSetsInOneOrderSoTheSameGateHasOneVersion() {
        MarketGate gate = gate(List.of("RO"), List.of(RoleFamily.FULLSTACK, RoleFamily.BACKEND));

        assertThat(gate.roleFamilies()).containsExactly(RoleFamily.BACKEND, RoleFamily.FULLSTACK);
        assertThat(gate.remoteOpenTo()).isEmpty();
    }

    @Test
    void refusesUnknownBecauseUnknownPassesByRule() {
        assertThatThrownBy(() -> gate(List.of("RO"), List.of(RoleFamily.UNKNOWN)))
                .hasMessageContaining("never names an unknown role family");
    }

    @Test
    void refusesACountryThatIsNotAnIsoCode() {
        assertThatThrownBy(() -> gate(List.of("Romania"), List.of(RoleFamily.BACKEND)))
                .hasMessageContaining("ISO 3166 alpha-2");
    }

    @Test
    void refusesAGateThatCountsNothing() {
        assertThatThrownBy(() -> gate(List.of(), List.of(RoleFamily.BACKEND))).hasMessageContaining("countries");
    }

    private static MarketGate gate(List<String> countries, List<RoleFamily> families) {
        return new MarketGate(
                "romania-jvm",
                countries,
                null,
                families,
                List.of(RoleStack.JVM),
                List.of(Seniority.SENIOR),
                List.of("en"));
    }
}
