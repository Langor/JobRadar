package dev.jobradar.radar.scoring;

import dev.jobradar.radar.interpretation.EmploymentType;
import dev.jobradar.radar.interpretation.Names;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RoleStack;
import dev.jobradar.radar.interpretation.Seniority;
import dev.jobradar.radar.interpretation.SkillDictionary;
import dev.jobradar.radar.interpretation.WorkArrangement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * How one intent ranks vacancies (ADR-0010): a gate, exclusions through derived attributes, points for core
 * skills, capped points for adjacent ones, and bonuses and penalties that each test one condition. The conditions
 * a term may test are a closed set, because the rules are code; the lists they test are configuration. Nothing
 * here matches a substring (invariant 12), and nothing here looks at whether a vacancy is still open, because
 * status is not part of a score (invariant 6).
 *
 * <p>Unknown never excludes (invariant 4): a vacancy whose seniority or role family could not be derived is kept
 * and flagged, which is rule code rather than a value a profile can name.
 */
public record ScoringProfile(
        String name,
        Gate gate,
        Exclusions exclusions,
        CoreSkills core,
        AdjacentSkills adjacent,
        List<Term> bonuses,
        List<Term> penalties) {

    public ScoringProfile {
        Names.requireKey("A profile name", name);
        Objects.requireNonNull(gate, "Profile " + name + " needs a gate");
        exclusions = exclusions == null ? new Exclusions(null, null, null, null) : exclusions;
        Objects.requireNonNull(core, "Profile " + name + " needs core skills");
        adjacent = adjacent == null ? new AdjacentSkills(1, 0, List.of()) : adjacent;
        bonuses = List.copyOf(sortedTerms(bonuses));
        penalties = List.copyOf(sortedTerms(penalties));

        Set<String> both = new HashSet<>(core.skills());
        both.retainAll(adjacent.skills());
        if (!both.isEmpty()) {
            throw new IllegalArgumentException("Profile " + name + " counts " + both + " as both core and adjacent");
        }
        Set<String> termKeys = new HashSet<>();
        for (Term term : Stream.concat(bonuses.stream(), penalties.stream()).toList()) {
            if (!termKeys.add(term.key())) {
                throw new IllegalArgumentException("Profile " + name + " has two terms named " + term.key());
            }
            if (term.roleFamily() != null && exclusions.roleFamilies().contains(term.roleFamily())) {
                throw new IllegalArgumentException(
                        "Term " + term.key() + " of profile " + name + " can never apply: its role family is excluded");
            }
        }
        Set<RoleStack> contradicted = new HashSet<>(gate.roleStacks());
        contradicted.retainAll(exclusions.roleStacks());
        if (!contradicted.isEmpty()) {
            throw new IllegalArgumentException(
                    "Profile " + name + " both requires and excludes the role stacks " + contradicted);
        }
    }

    /** What the profile names that the dictionary does not define, each as a readable problem. */
    public List<String> problemsWith(SkillDictionary dictionary) {
        List<String> problems = new ArrayList<>();
        Stream.of(core.skills(), adjacent.skills())
                .flatMap(List::stream)
                .filter(skill -> !dictionary.knowsSkill(skill))
                .forEach(skill -> problems.add("profile " + name + " counts " + skill + ", which is not a skill"));
        for (Term term : Stream.concat(bonuses.stream(), penalties.stream()).toList()) {
            if (term.skill() != null && !dictionary.knowsSkill(term.skill())) {
                problems.add("term " + term.key() + " of profile " + name + " names skill " + term.skill()
                        + ", which is not a skill");
            }
            if (term.skillCategory() != null && !dictionary.knowsCategory(term.skillCategory())) {
                problems.add("term " + term.key() + " of profile " + name + " names category " + term.skillCategory()
                        + ", which is not a category");
            }
        }
        return problems;
    }

    private static List<Term> sortedTerms(List<Term> terms) {
        if (terms == null) {
            return List.of();
        }
        return terms.stream()
                .map(term -> Objects.requireNonNull(term, "term"))
                .sorted(Comparator.comparing(Term::key))
                .toList();
    }

    /** Only vacancies of these stacks are scored at all; the profile's own threshold, before any points. */
    public record Gate(List<RoleStack> roleStacks) {

        public Gate {
            roleStacks = List.copyOf(Names.asSet(roleStacks, ScoringProfile::named, Comparator.naturalOrder()));
            if (roleStacks.isEmpty()) {
                throw new IllegalArgumentException("A gate names at least one role stack");
            }
        }
    }

    /**
     * Exclusions through derived attributes, never through words in a title (ADR-0010).
     *
     * @param seniorityBelow vacancies below this level are excluded; none when absent
     * @param requiredLanguages a vacancy that requires one of these languages is excluded
     */
    public record Exclusions(
            Seniority seniorityBelow,
            List<RoleFamily> roleFamilies,
            List<RoleStack> roleStacks,
            List<String> requiredLanguages) {

        public Exclusions {
            if (seniorityBelow != null) {
                named(seniorityBelow);
            }
            roleFamilies = List.copyOf(Names.asSet(roleFamilies, ScoringProfile::named, Comparator.naturalOrder()));
            roleStacks = List.copyOf(Names.asSet(roleStacks, ScoringProfile::named, Comparator.naturalOrder()));
            requiredLanguages =
                    List.copyOf(Names.asSet(requiredLanguages, Names::requireLanguage, Comparator.naturalOrder()));
        }
    }

    /** Points for every core skill a vacancy asks for. */
    public record CoreSkills(int points, List<String> skills) {

        public CoreSkills {
            requirePositive("Core points", points);
            skills = List.copyOf(
                    Names.asSet(skills, skill -> Names.requireKey("A core skill", skill), Comparator.naturalOrder()));
            if (skills.isEmpty()) {
                throw new IllegalArgumentException("A profile needs at least one core skill");
            }
        }
    }

    /**
     * Points for adjacent skills, capped, so a long description cannot win on volume alone; the cap shows as a
     * term of its own (ADR-0010).
     */
    public record AdjacentSkills(int points, int cap, List<String> skills) {

        public AdjacentSkills {
            requirePositive("Adjacent points", points);
            if (cap < 0) {
                throw new IllegalArgumentException("An adjacent cap cannot be negative, was " + cap);
            }
            skills = List.copyOf(Names.asSet(
                    skills, skill -> Names.requireKey("An adjacent skill", skill), Comparator.naturalOrder()));
        }
    }

    /**
     * A bonus or a penalty: points added or taken away when exactly one condition holds. Which list a term is in
     * says whether it adds or subtracts, so points are always positive.
     *
     * @param city a normalised city key such as {@code bucharest}
     * @param remoteScope a country a remote vacancy must be open to, as an ISO 3166 alpha-2 code
     * @param country a country the vacancy is placed in, as an ISO 3166 alpha-2 code: where it is based, which a
     *     remote vacancy open to a whole continent is not
     */
    public record Term(
            String key,
            int points,
            String skill,
            String skillCategory,
            String city,
            Seniority seniority,
            EmploymentType employmentType,
            WorkArrangement workArrangement,
            RoleFamily roleFamily,
            String remoteScope,
            String country) {

        public Term {
            Names.requireKey("A term key", key);
            requirePositive("Points of term " + key, points);
            long conditions = Stream.of(
                            skill,
                            skillCategory,
                            city,
                            seniority,
                            employmentType,
                            workArrangement,
                            roleFamily,
                            remoteScope,
                            country)
                    .filter(Objects::nonNull)
                    .count();
            if (conditions != 1) {
                throw new IllegalArgumentException("Term " + key + " tests exactly one of skill, skill-category, city,"
                        + " seniority, employment-type, work-arrangement, role-family, remote-scope and country;"
                        + " it names " + conditions);
            }
            if (skill != null) {
                Names.requireKey("The skill of term " + key, skill);
            }
            if (skillCategory != null) {
                Names.requireKey("The category of term " + key, skillCategory);
            }
            if (city != null) {
                Names.requireKey("The city of term " + key, city);
            }
            if (remoteScope != null) {
                Names.requireCountry(remoteScope);
            }
            if (country != null) {
                Names.requireCountry(country);
            }
            Stream.of(seniority, employmentType, workArrangement, roleFamily)
                    .filter(Objects::nonNull)
                    .forEach(value -> named((Enum<?>) value));
        }
    }

    private static <T extends Enum<?>> T named(T value) {
        if (value.name().equals("UNKNOWN")) {
            throw new IllegalArgumentException(
                    "A profile never names unknown; a vacancy with an unknown attribute is kept by rule (invariant 4)");
        }
        return value;
    }

    private static void requirePositive(String what, int points) {
        if (points <= 0) {
            throw new IllegalArgumentException(what + " must be positive, was " + points);
        }
    }
}
