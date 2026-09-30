package dev.jobradar.radar.interpretation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.interpretation.Interpretation.Attribute;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class InterpreterTest {

    private static final Interpreter INTERPRETER =
            new Interpreter(CommittedRules.attributes(), CommittedRules.dictionary());

    private static Interpretation read(
            String title, String description, List<String> locations, Map<String, String> fields) {
        return INTERPRETER.interpret(new PostingText(title, description, locations, Optional.empty(), fields));
    }

    private static Interpretation read(String title, String description) {
        return read(title, description, List.of(), Map.of());
    }

    @Test
    void findsSkillsOnWordBoundariesOnly() {
        Interpretation interpretation =
                read("Frontend Developer", "Strong JavaScript, a scalable design, and the rest of the stack.");

        // invariant 12: java is not in JavaScript, scala is not in scalable, REST is not "the rest".
        assertThat(interpretation.skills())
                .extracting(SkillMatcher.Mention::skill)
                .doesNotContain("java", "scala", "rest");
    }

    @Test
    void marksWhereASkillWasFoundAndCountsItsParent() {
        Interpretation interpretation = read("Senior Java Developer", "We run on OpenShift and expose REST APIs.");

        assertThat(interpretation.skills()).contains(new SkillMatcher.Mention("java", "java", true));
        assertThat(interpretation.skills())
                .extracting(SkillMatcher.Mention::skill)
                .contains("openshift", "kubernetes", "rest");
    }

    @Test
    void readsOneLevelAndFindsTwoContradictory() {
        assertThat(read("Senior Java Developer", "").effective(Attribute.SENIORITY))
                .isEqualTo("senior");
        assertThat(read("Senior Software Architect", "").effective(Attribute.SENIORITY))
                .isEqualTo("principal");
        // ADR-0018 §6: "Regular-Senior" is not first-match-wins, it is unknown.
        assertThat(read("Regular-Senior Java Developer", "").effective(Attribute.SENIORITY))
                .isEqualTo("unknown");
        assertThat(read("Java Developer", "You have 6+ years of experience.").effective(Attribute.SENIORITY))
                .isEqualTo("senior");
    }

    @Test
    void readsTheRoleFamilyAndStackFromTheTitle() {
        Interpretation backend = read("Java Developer", "");
        assertThat(backend.effective(Attribute.ROLE_FAMILY)).isEqualTo("backend");
        assertThat(backend.effective(Attribute.ROLE_STACK)).isEqualTo("jvm");

        Interpretation fullstack = read("Java & Angular Developer", "");
        assertThat(fullstack.effective(Attribute.ROLE_FAMILY)).isEqualTo("fullstack");
        assertThat(fullstack.effective(Attribute.ROLE_STACK)).isEqualTo("jvm");

        // ADR-0010 §1: a DevOps role with Java in its title is devops, not a java substring.
        assertThat(read("DevOps Engineer (Java, Spring, SQL)", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("devops");
        assertThat(read("Account Executive", "").effective(Attribute.ROLE_FAMILY))
                .isEqualTo("other");
        assertThat(read("Software Engineer", "").effective(Attribute.ROLE_STACK))
                .isEqualTo("unknown");
        assertThat(read("Java / Python Developer", "").effective(Attribute.ROLE_STACK))
                .isEqualTo("unknown");
    }

    @Test
    void readsCitiesAndCountriesHoweverTheyAreWritten() {
        Interpretation interpretation =
                read("Java Developer", "", List.of("BUCURESTI ,, RO", "Cluj-Napoca, Cluj County, Romania"), Map.of());

        assertThat(interpretation.values(Attribute.CITY)).containsExactlyInAnyOrder("bucharest", "cluj-napoca");
        assertThat(interpretation.values(Attribute.COUNTRY)).containsExactly("RO");
    }

    @Test
    void takesTheProviderFieldBeforeTheText() {
        Interpretation interpretation =
                read("Java Developer", "Fully remote position.", List.of("Bucharest"), Map.of("workplace", "Hybrid"));

        assertThat(interpretation.effective(Attribute.WORK_ARRANGEMENT)).isEqualTo("hybrid");
        // The weaker candidate is kept beside it, so the conflict is visible (ADR-0018 §1).
        assertThat(interpretation.attributes())
                .filteredOn(derived -> derived.attribute() == Attribute.WORK_ARRANGEMENT)
                .extracting(Interpretation.Derived::value)
                .contains("hybrid", "remote");
    }

    @Test
    void opensARemotePostingToTheCountriesOfItsRegion() {
        Interpretation interpretation =
                read("Java Developer", "", List.of("Remote - EMEA"), Map.of("workplace", "remote"));

        assertThat(interpretation.values(Attribute.REMOTE_SCOPE)).contains("europe", "RO");
        assertThat(read("Java Developer", "", List.of("Remote"), Map.of("workplace", "remote"))
                        .values(Attribute.REMOTE_SCOPE))
                .containsExactly("unknown");
    }

    @Test
    void takesAFixedTermInTheTextOverAProvidersFullTime() {
        Interpretation interpretation = read(
                "Java Developer", "This is a 12-month contract.", List.of(), Map.of("employment_type", "FULL_TIME"));

        assertThat(interpretation.effective(Attribute.EMPLOYMENT_TYPE)).isEqualTo("fixed_term");
        assertThat(read("Java Developer", "", List.of(), Map.of("employment_type", "Full-time"))
                        .effective(Attribute.EMPLOYMENT_TYPE))
                .isEqualTo("permanent");
    }

    @Test
    void requiresALanguageOnlyWhereThePostingSaysSo() {
        assertThat(read("Java Developer", "Fluent German is required.").values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("de");
        assertThat(read("Java Developer", "German would be an advantage.").values(Attribute.LANGUAGE_REQUIREMENT))
                .isEmpty();
        assertThat(read("Java Developer with French", "").values(Attribute.LANGUAGE_REQUIREMENT))
                .containsExactly("fr");
    }

    @Test
    void saysUnknownWhenNothingSays() {
        Interpretation interpretation = read("Engineer", "");

        assertThat(interpretation.effective(Attribute.WORK_ARRANGEMENT)).isEqualTo("unknown");
        assertThat(interpretation.effective(Attribute.EMPLOYMENT_TYPE)).isEqualTo("unknown");
    }
}
