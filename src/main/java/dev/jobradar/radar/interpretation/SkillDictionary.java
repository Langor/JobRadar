package dev.jobradar.radar.interpretation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Canonical skills with the aliases that name them, their parents and the categories rules refer to (ADR-0008,
 * ADR-0010). A skill is matched on word boundaries by its aliases, never as a substring (invariant 12); a parent
 * is counted whenever its child is, so OpenShift also yields Kubernetes. A dictionary that exists is consistent:
 * keys and aliases are unique, parents and category members exist and no skill is its own ancestor.
 */
public record SkillDictionary(List<Skill> skills, List<Category> categories) {

    public SkillDictionary {
        skills = List.copyOf(sortedByKey(Objects.requireNonNull(skills, "skills"), Skill::key));
        categories = categories == null ? List.of() : List.copyOf(sortedByKey(categories, Category::key));
        Map<String, Skill> byKey = new HashMap<>();
        Map<String, String> ownerOfAlias = new HashMap<>();
        for (Skill skill : skills) {
            if (byKey.put(skill.key(), skill) != null) {
                throw new IllegalArgumentException("Skill " + skill.key() + " is defined twice");
            }
            for (String alias : skill.aliases()) {
                String owner = ownerOfAlias.putIfAbsent(alias, skill.key());
                if (owner != null) {
                    throw new IllegalArgumentException(
                            "Alias '" + alias + "' names both " + owner + " and " + skill.key());
                }
            }
        }
        for (Skill skill : skills) {
            requireNoCycleFrom(skill, byKey);
        }
        Set<String> categoryKeys = new HashSet<>();
        for (Category category : categories) {
            if (!categoryKeys.add(category.key())) {
                throw new IllegalArgumentException("Category " + category.key() + " is defined twice");
            }
            for (String member : category.skills()) {
                if (!byKey.containsKey(member)) {
                    throw new IllegalArgumentException(
                            "Category " + category.key() + " names " + member + ", which is not a skill");
                }
            }
        }
    }

    public boolean knowsSkill(String key) {
        return skills.stream().anyMatch(skill -> skill.key().equals(key));
    }

    public boolean knowsCategory(String key) {
        return categories.stream().anyMatch(category -> category.key().equals(key));
    }

    private static void requireNoCycleFrom(Skill skill, Map<String, Skill> byKey) {
        Set<String> seen = new HashSet<>();
        Skill current = skill;
        while (current.parent() != null) {
            if (!seen.add(current.key())) {
                throw new IllegalArgumentException("Skill " + skill.key() + " is its own ancestor");
            }
            Skill parent = byKey.get(current.parent());
            if (parent == null) {
                throw new IllegalArgumentException(
                        "Skill " + current.key() + " has parent " + current.parent() + ", which is not a skill");
            }
            current = parent;
        }
    }

    private static <T> List<T> sortedByKey(List<T> items, Function<T, String> key) {
        return items.stream()
                .map(item -> Objects.requireNonNull(item, "entry"))
                .sorted(Comparator.comparing(key))
                .toList();
    }

    /**
     * One canonical skill. Aliases are compared in lower case and sorted, since their order means nothing.
     *
     * @param parent the skill this one counts towards, or none
     * @param exact aliases matched as written, for a skill whose name is also an ordinary word: "REST" is an
     *     architecture, "the rest of the team" is not
     */
    public record Skill(String key, String name, List<String> aliases, String parent, List<String> exact) {

        public Skill {
            Names.requireKey("A skill key", key);
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Skill " + key + " needs a name");
            }
            aliases = aliases == null ? List.of() : aliases;
            exact = exact == null ? List.of() : exact;
            if (aliases.isEmpty() && exact.isEmpty()) {
                throw new IllegalArgumentException("Skill " + key + " needs at least one alias");
            }
            List<String> normalised = new ArrayList<>();
            for (String alias : aliases) {
                String folded = Objects.requireNonNull(alias, "alias").strip().toLowerCase(Locale.ROOT);
                if (folded.isEmpty()) {
                    throw new IllegalArgumentException("Skill " + key + " has a blank alias");
                }
                normalised.add(folded);
            }
            aliases = List.copyOf(normalised.stream().distinct().sorted().toList());
            List<String> written = new ArrayList<>();
            for (String alias : exact) {
                String kept = Objects.requireNonNull(alias, "alias").strip();
                if (kept.isEmpty()) {
                    throw new IllegalArgumentException("Skill " + key + " has a blank exact alias");
                }
                written.add(kept);
            }
            exact = List.copyOf(written.stream().distinct().sorted().toList());
            if (parent != null) {
                Names.requireKey("A parent key", parent);
                if (parent.equals(key)) {
                    throw new IllegalArgumentException("Skill " + key + " is its own parent");
                }
            }
        }
    }

    /** A named group of skills a rule can refer to, such as the legacy Java EE stack of ADR-0010. */
    public record Category(String key, String name, List<String> skills) {

        public Category {
            Names.requireKey("A category key", key);
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Category " + key + " needs a name");
            }
            if (skills == null || skills.isEmpty()) {
                throw new IllegalArgumentException("Category " + key + " needs at least one skill");
            }
            skills = List.copyOf(skills.stream()
                    .map(member -> Names.requireKey("A member of category " + key, member))
                    .distinct()
                    .sorted()
                    .toList());
        }
    }
}
