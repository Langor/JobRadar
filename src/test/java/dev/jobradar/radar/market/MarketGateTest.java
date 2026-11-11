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

    @Test
    void passesAVacancyThatStatesWhatTheGateNames() {
        MarketGate.Judgement inTheCountry = MARKET.judge(described("RO", "hybrid", List.of(), "backend", "jvm", "en"));
        MarketGate.Judgement remoteToIt =
                MARKET.judge(described("DE", "remote", List.of("PL", "RO"), "fullstack", "jvm", "ru"));
        MarketGate.Judgement remoteToAll =
                MARKET.judge(described("US", "remote", List.of("worldwide"), "backend", "jvm", "en"));

        assertThat(List.of(inTheCountry, remoteToIt, remoteToAll)).allMatch(MarketGate.Judgement::certain);
    }

    @Test
    void failsAVacancyThatStatesSomethingElse() {
        assertThat(MARKET.judge(described("DE", "onsite", List.of(), "backend", "jvm", "en"))
                        .passes())
                .as("located elsewhere and not remote")
                .isFalse();
        assertThat(MARKET.judge(described("US", "remote", List.of("US"), "backend", "jvm", "en"))
                        .passes())
                .as("remote, and not open to the gate's country")
                .isFalse();
        assertThat(MARKET.judge(described("RO", "hybrid", List.of(), "frontend", "jvm", "en"))
                        .passes())
                .isFalse();
        assertThat(MARKET.judge(described("RO", "hybrid", List.of(), "backend", "python", "en"))
                        .passes())
                .isFalse();
        assertThat(MARKET.judge(described("RO", "hybrid", List.of(), "backend", "jvm", "de"))
                        .passes())
                .as("written in a language the gate does not count")
                .isFalse();
        assertThat(MARKET.judge(new MarketGate.Described(
                                List.of("RO"), "hybrid", List.of(), "backend", "jvm", "senior", List.of("en", "ro")))
                        .passes())
                .as("written in English and asking for Romanian")
                .isFalse();
    }

    @Test
    void passesOnAnUnknownAndNamesIt() {
        MarketGate.Judgement noStack = MARKET.judge(described("RO", "hybrid", List.of(), "backend", "unknown", "en"));
        MarketGate.Judgement openToWhom =
                MARKET.judge(described("US", "remote", List.of("unknown"), "backend", "jvm", "en"));
        MarketGate.Judgement abroadMaybeRemote =
                MARKET.judge(described("IN", "unknown", List.of(), "backend", "jvm", "en"));
        MarketGate.Judgement noLanguage = MARKET.judge(
                new MarketGate.Described(List.of("RO"), "hybrid", List.of(), "unknown", "jvm", "unknown", List.of()));

        // Unknown never excludes (invariant 4); a slice counts the certain ones and states the rest.
        assertThat(noStack.passes()).isTrue();
        assertThat(noStack.certain()).isFalse();
        assertThat(noStack.unknown()).containsExactly("role stack");
        assertThat(openToWhom.unknown()).containsExactly("place");
        assertThat(abroadMaybeRemote.unknown()).containsExactly("place");
        assertThat(noLanguage.unknown()).containsExactly("role family", "seniority", "language");
    }

    @Test
    void aStatedMismatchFailsWhateverElseIsUnknown() {
        MarketGate.Judgement judgement = MARKET.judge(described("RO", "hybrid", List.of(), "unknown", "dotnet", "en"));

        assertThat(judgement.passes()).isFalse();
        assertThat(judgement.unknown()).isEmpty();
    }

    private static final MarketGate MARKET = new MarketGate(
            "romania-jvm",
            List.of("RO"),
            List.of("RO"),
            List.of(RoleFamily.BACKEND, RoleFamily.FULLSTACK),
            List.of(RoleStack.JVM),
            List.of(Seniority.MID, Seniority.SENIOR, Seniority.LEAD),
            List.of("en", "ru"));

    private static MarketGate.Described described(
            String country, String arrangement, List<String> scope, String family, String stack, String language) {
        return new MarketGate.Described(
                List.of(country), arrangement, scope, family, stack, "senior", List.of(language));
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
