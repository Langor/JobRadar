package dev.jobradar.radar.scoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RoleStack;
import dev.jobradar.radar.interpretation.Seniority;
import dev.jobradar.radar.interpretation.SkillDictionary;
import dev.jobradar.radar.interpretation.SkillDictionary.Category;
import dev.jobradar.radar.interpretation.SkillDictionary.Skill;
import dev.jobradar.radar.scoring.ScoringProfile.AdjacentSkills;
import dev.jobradar.radar.scoring.ScoringProfile.CoreSkills;
import dev.jobradar.radar.scoring.ScoringProfile.Exclusions;
import dev.jobradar.radar.scoring.ScoringProfile.Gate;
import dev.jobradar.radar.scoring.ScoringProfile.Term;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScoringProfileTest {

    private static final Gate JVM = new Gate(List.of(RoleStack.JVM));
    private static final CoreSkills CORE = new CoreSkills(3, List.of("java"));

    @Test
    void acceptsATermThatTestsOneCondition() {
        Term fullstack = term("fullstack-role", null, RoleFamily.FULLSTACK);

        ScoringProfile profile =
                profile(List.of(), List.of(fullstack), new Exclusions(Seniority.MID, null, null, null));

        assertThat(profile.penalties()).containsExactly(fullstack);
    }

    @Test
    void refusesATermThatTestsTwoConditions() {
        assertThatThrownBy(() -> new Term("mixed", 3, "kotlin", null, "bucharest", null, null, null, null, null, null))
                .hasMessageContaining("exactly one of")
                .hasMessageContaining("it names 2");
    }

    @Test
    void refusesUnknownBecauseUnknownIsKeptByRule() {
        assertThatThrownBy(() -> new Exclusions(Seniority.UNKNOWN, null, null, null))
                .hasMessageContaining("never names unknown");
    }

    @Test
    void refusesASkillCountedAsBothCoreAndAdjacent() {
        assertThatThrownBy(() -> new ScoringProfile(
                        "overlap", JVM, null, CORE, new AdjacentSkills(1, 6, List.of("java")), null, null))
                .hasMessageContaining("as both core and adjacent");
    }

    @Test
    void refusesATermThatCanNeverApply() {
        Exclusions noFullstack = new Exclusions(null, List.of(RoleFamily.FULLSTACK), null, null);

        assertThatThrownBy(() ->
                        profile(List.of(), List.of(term("fullstack-role", null, RoleFamily.FULLSTACK)), noFullstack))
                .hasMessageContaining("can never apply");
    }

    @Test
    void refusesAStackItBothRequiresAndExcludes() {
        Exclusions noJvm = new Exclusions(null, null, List.of(RoleStack.JVM), null);

        assertThatThrownBy(() -> profile(List.of(), List.of(), noJvm))
                .hasMessageContaining("both requires and excludes");
    }

    @Test
    void namesEverySkillAndCategoryTheDictionaryDoesNotDefine() {
        SkillDictionary dictionary = new SkillDictionary(
                List.of(new Skill("java", "Java", List.of("java"), null, List.of())),
                List.of(new Category("jvm-languages", "JVM languages", List.of("java"))));
        ScoringProfile profile = new ScoringProfile(
                "gaps",
                JVM,
                null,
                CORE,
                new AdjacentSkills(1, 6, List.of("kotlin")),
                List.of(term("kotlin-required", "kotlin", null)),
                List.of(new Term("legacy-stack", 6, null, "legacy", null, null, null, null, null, null, null)));

        assertThat(profile.problemsWith(dictionary))
                .containsExactly(
                        "profile gaps counts kotlin, which is not a skill",
                        "term kotlin-required of profile gaps names skill kotlin, which is not a skill",
                        "term legacy-stack of profile gaps names category legacy, which is not a category");
    }

    @Test
    void refusesTwoProfilesWithOneName() {
        ScoringProfile profile = profile(List.of(), List.of(), null);

        assertThatThrownBy(() -> new ScoringProfileFile(List.of(profile, profile)))
                .hasMessageContaining("Two profiles are named");
    }

    private static ScoringProfile profile(List<Term> bonuses, List<Term> penalties, Exclusions exclusions) {
        return new ScoringProfile("bucharest-onsite", JVM, exclusions, CORE, null, bonuses, penalties);
    }

    private static Term term(String key, String skill, RoleFamily roleFamily) {
        return new Term(key, 3, skill, null, null, null, null, null, roleFamily, null, null);
    }
}
