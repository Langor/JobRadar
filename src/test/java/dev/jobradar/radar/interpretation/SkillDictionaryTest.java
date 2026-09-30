package dev.jobradar.radar.interpretation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.radar.interpretation.SkillDictionary.Category;
import dev.jobradar.radar.interpretation.SkillDictionary.Skill;
import java.util.List;
import org.junit.jupiter.api.Test;

class SkillDictionaryTest {

    private static final Skill KUBERNETES =
            new Skill("kubernetes", "Kubernetes", List.of("kubernetes", "k8s"), null, List.of());

    @Test
    void comparesAliasesInLowerCaseAndInOneOrder() {
        Skill skill = new Skill(
                "openshift", "OpenShift", List.of(" OpenShift ", "ocp", "openshift"), "kubernetes", List.of());

        assertThat(skill.aliases()).containsExactly("ocp", "openshift");
    }

    @Test
    void knowsItsSkillsAndCategories() {
        SkillDictionary dictionary = new SkillDictionary(
                List.of(KUBERNETES, new Skill("struts", "Struts", List.of("struts"), null, List.of())),
                List.of(new Category("legacy", "Legacy Java EE", List.of("struts"))));

        assertThat(dictionary.knowsSkill("kubernetes")).isTrue();
        assertThat(dictionary.knowsSkill("struts2")).isFalse();
        assertThat(dictionary.knowsCategory("legacy")).isTrue();
    }

    @Test
    void refusesAnAliasThatNamesTwoSkills() {
        Skill spring = new Skill("spring-boot", "Spring Boot", List.of("spring"), null, List.of());
        Skill framework = new Skill("spring-framework", "Spring", List.of("spring"), null, List.of());

        assertThatThrownBy(() -> new SkillDictionary(List.of(spring, framework), null))
                .hasMessageContaining("Alias 'spring' names both");
    }

    @Test
    void refusesAParentThatIsNotASkill() {
        Skill openshift = new Skill("openshift", "OpenShift", List.of("openshift"), "kubernetes", List.of());

        assertThatThrownBy(() -> new SkillDictionary(List.of(openshift), null))
                .hasMessageContaining("parent kubernetes, which is not a skill");
    }

    @Test
    void refusesASkillThatIsItsOwnAncestor() {
        Skill a = new Skill("a", "A", List.of("a"), "b", List.of());
        Skill b = new Skill("b", "B", List.of("b"), "a", List.of());

        assertThatThrownBy(() -> new SkillDictionary(List.of(a, b), null)).hasMessageContaining("its own ancestor");
    }

    @Test
    void refusesACategoryOfUndefinedSkills() {
        assertThatThrownBy(() -> new SkillDictionary(
                        List.of(KUBERNETES), List.of(new Category("legacy", "Legacy", List.of("struts")))))
                .hasMessageContaining("names struts, which is not a skill");
    }

    @Test
    void refusesAKeyThatIsNotLowerKebabCase() {
        assertThatThrownBy(() -> new Skill("Spring Boot", "Spring Boot", List.of("spring boot"), null, List.of()))
                .hasMessageContaining("lower-kebab-case");
    }
}
