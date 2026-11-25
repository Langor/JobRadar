package dev.jobradar.radar.scoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import dev.jobradar.radar.interpretation.CommittedRules;
import dev.jobradar.radar.interpretation.EmploymentType;
import dev.jobradar.radar.interpretation.Interpretation;
import dev.jobradar.radar.interpretation.Interpreter;
import dev.jobradar.radar.interpretation.PostingText;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RoleStack;
import dev.jobradar.radar.interpretation.Seniority;
import dev.jobradar.radar.interpretation.SkillDictionary;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ScorerTest {

    private static final SkillDictionary DICTIONARY = CommittedRules.dictionary();
    private static final Interpreter INTERPRETER = new Interpreter(CommittedRules.attributes(), DICTIONARY);
    private static final ScoringProfile PROFILE = new ScoringProfile(
            "city",
            new ScoringProfile.Gate(List.of(RoleStack.JVM)),
            new ScoringProfile.Exclusions(
                    Seniority.MID, List.of(RoleFamily.DEVOPS), List.of(RoleStack.PYTHON), List.of("de")),
            new ScoringProfile.CoreSkills(3, List.of("java", "spring-boot")),
            new ScoringProfile.AdjacentSkills(1, 2, List.of("kotlin", "redis", "docker", "kafka")),
            List.of(new ScoringProfile.Term(
                    "bucharest", 4, null, null, "bucharest", null, null, null, null, null, null)),
            List.of(
                    new ScoringProfile.Term("legacy", 6, null, "legacy", null, null, null, null, null, null, null),
                    new ScoringProfile.Term(
                            "b2b", 1, null, null, null, null, EmploymentType.B2B, null, null, null, null)));

    private final Scorer scorer = new Scorer(DICTIONARY);

    private static Interpretation posting(String title, String description) {
        return INTERPRETER.interpret(
                new PostingText(title, description, List.of("Bucharest, Romania"), Optional.empty(), Map.of()));
    }

    @Test
    void givesACountryBonusToAVacancyPlacedThereAndNotToOneOpenToItsContinent() {
        ScoringProfile remote = new ScoringProfile(
                "remote",
                new ScoringProfile.Gate(List.of(RoleStack.JVM)),
                new ScoringProfile.Exclusions(null, List.of(), List.of(), List.of()),
                new ScoringProfile.CoreSkills(3, List.of("java")),
                new ScoringProfile.AdjacentSkills(1, 2, List.of("kotlin")),
                List.of(new ScoringProfile.Term("serbia", 2, null, null, null, null, null, null, null, null, "RS")),
                List.of());
        Interpretation inSerbia = INTERPRETER.interpret(new PostingText(
                "Senior Java Developer", "Java.", List.of("Remote (Serbia)"), Optional.empty(), Map.of()));
        Interpretation inEurope = INTERPRETER.interpret(new PostingText(
                "Senior Java Developer",
                "Java.",
                List.of(),
                Optional.empty(),
                Map.of("workplace", "remote", "remote_scope", "Romania, Serbia, Spain")));

        assertThat(scorer.score(remote, inSerbia).terms())
                .extracting(Term::kind, Term::rule, Term::points)
                .contains(tuple(Term.Kind.BONUS, "serbia", 2));
        assertThat(scorer.score(remote, inEurope).terms())
                .extracting(Term::rule)
                .doesNotContain("serbia");
    }

    @Test
    void addsSkillsTermsAndShowsTheCap() {
        Score score = scorer.score(
                PROFILE, posting("Senior Java Developer", "Spring Boot, Kotlin, Redis, Docker, Kafka, and Struts."));

        assertThat(score.excluded()).isFalse();
        assertThat(score.terms())
                .extracting(Term::kind, Term::rule, Term::points)
                .contains(
                        tuple(Term.Kind.CORE, "java", 3),
                        tuple(Term.Kind.CORE, "spring-boot", 3),
                        tuple(Term.Kind.CAP, "adjacent-cap", -2),
                        tuple(Term.Kind.BONUS, "bucharest", 4),
                        tuple(Term.Kind.PENALTY, "legacy", -6));
        // Four adjacent found, two counted: 3 + 3 + 4 - 2 + 4 - 6.
        assertThat(score.total()).isEqualTo(6);
        assertThat(score.terms())
                .filteredOn(term -> term.rule().equals("java"))
                .singleElement()
                .satisfies(term -> assertThat(term.evidence()).containsEntry("in", "title"));
    }

    @Test
    void excludesThroughDerivedAttributes() {
        assertThat(scorer.score(PROFILE, posting("Junior Java Developer", "")).exclusion())
                .contains("level junior, below mid");
        assertThat(scorer.score(PROFILE, posting("DevOps Engineer (Java, Spring, SQL)", ""))
                        .exclusion())
                .contains("role family devops");
        assertThat(scorer.score(PROFILE, posting("Python Developer", "")).exclusion())
                .hasValueSatisfying(reason -> assertThat(reason).contains("python"));
        assertThat(scorer.score(PROFILE, posting("Senior Java Developer", "Fluent German is required."))
                        .exclusion())
                .contains("requires the de language");
    }

    @Test
    void neverExcludesOnAnUnknown() {
        // Level, role and stack all unknown: scored, and the report asks for a look (invariant 4).
        assertThat(scorer.score(PROFILE, posting("Engineer", "")).excluded()).isFalse();
    }
}
