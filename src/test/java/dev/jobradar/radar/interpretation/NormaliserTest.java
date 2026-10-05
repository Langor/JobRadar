package dev.jobradar.radar.interpretation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The committed normalisation rules on titles and names the archive holds. */
class NormaliserTest {

    private static final Normaliser RULES = new Normaliser(CommittedRules.normalisation());

    @Test
    void dropsTheLegalFormAnEmployerNameEndsWith() {
        assertThat(RULES.employer("ENDAVA ROMANIA S.R.L.")).isEqualTo("endava romania");
        assertThat(RULES.employer("NTT DATA Romania SA")).isEqualTo("ntt data romania");
        assertThat(RULES.employer("BINANCE SHOES S.R.L.")).isEqualTo("binance shoes");
        assertThat(RULES.employer("L'Oréal Romania")).isEqualTo("loreal romania");
    }

    @Test
    void keepsANameThatIsNothingButALegalForm() {
        assertThat(RULES.employer("S.A.")).isEqualTo("sa");
    }

    @Test
    void keepsTwoEmployersWhoseNamesShareAWordApart() {
        assertThat(RULES.employer("Deutsche Bank")).isNotEqualTo(RULES.employer("DEUTSCHE BAHN CARGO ROMANIA S.R.L."));
    }

    @Test
    void removesTheNoiseTheSourcesAddToOneTitle() {
        assertThat(RULES.title("Senior Backend Engineer_Spring Security (Remote, RO)"))
                .isEqualTo(RULES.title("Senior Backend Engineer_Spring Security"));
        assertThat(RULES.title("Senior Platform Engineer (Databricks & AWS) (m/f/d)"))
                .isEqualTo(RULES.title("Senior Platform Engineer (Databricks & AWS)"));
        assertThat(RULES.title("Full stack Developer - IT (Information Technology) - Bucuresti, Bucuresti, Romania"))
                .isEqualTo("full stack developer");
        assertThat(RULES.title("Full Stack Developer – Java / Spring Boot / Angular Job Ref. (X94X7WW3)"))
                .isEqualTo("full stack developer java spring boot angular");
        assertThat(RULES.title("Senior Java Engineer  - OMaaP - PSS @ING Hubs Romania"))
                .isEqualTo(RULES.title("Senior Java Engineer - OMaaP - PSS @ING Hubs Romania"));
    }

    @Test
    void keepsWhatTellsTwoPositionsApart() {
        // The five Luxoft postings of ADR-0004 stay five.
        List<String> titles = List.of(
                        "Senior Java Developer (Java 21, GCP)",
                        "Senior Java Developer (Remote)",
                        "Senior Java Developer (OpenShift, SAGA)",
                        "Senior Java Developer (MongoDB, GCP)",
                        "Senior Java Developer (Calypso / Murex)")
                .stream()
                .map(RULES::title)
                .toList();

        assertThat(titles.stream().distinct()).hasSize(5);
        assertThat(RULES.title("Senior C# Developer")).isNotEqualTo(RULES.title("Senior C++ Developer"));
        assertThat(RULES.title("Personal Banker - Brussels")).isNotEqualTo(RULES.title("Personal Banker - Wallonie"));
    }

    @Test
    void refusesANoisePatternThatIsNotARegularExpression() {
        assertThatThrownBy(() -> new NormalisationRules.Title(List.of("(unclosed")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("(unclosed");
    }

    @Test
    void refusesALegalFormWrittenOtherwiseThanFolded() {
        assertThatThrownBy(() -> new NormalisationRules.Employer(List.of("S.R.L.")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("S.R.L.");
    }
}
