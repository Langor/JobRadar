package dev.jobradar.radar.scoring;

import dev.jobradar.radar.interpretation.Interpretation;
import dev.jobradar.radar.interpretation.Interpretation.Attribute;
import dev.jobradar.radar.interpretation.Seniority;
import dev.jobradar.radar.interpretation.SkillDictionary;
import dev.jobradar.radar.interpretation.SkillMatcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Scores one content version by one profile (ADR-0010): a gate and exclusions through derived attributes, then
 * points for skills and terms, every one with its evidence. A score depends on the content, the profile, the
 * dictionary and the attribute rules, and on nothing else — never on whether the posting is still open (invariant
 * 6). An unknown attribute never excludes (invariant 4): the vacancy is scored and the report asks for a look.
 */
public class Scorer {

    private final SkillDictionary dictionary;

    public Scorer(SkillDictionary dictionary) {
        this.dictionary = Objects.requireNonNull(dictionary, "dictionary");
    }

    public Score score(ScoringProfile profile, Interpretation interpretation) {
        Optional<String> exclusion = exclusion(profile, interpretation);
        if (exclusion.isPresent()) {
            return Score.excluded(exclusion.get());
        }
        Map<String, SkillMatcher.Mention> mentioned = new LinkedHashMap<>();
        interpretation.skills().forEach(mention -> mentioned.putIfAbsent(mention.skill(), mention));
        List<Term> terms = new ArrayList<>();
        for (String skill : profile.core().skills()) {
            SkillMatcher.Mention mention = mentioned.get(skill);
            if (mention != null) {
                terms.add(new Term(
                        Term.Kind.CORE, skill, name(skill), profile.core().points(), evidence(mention)));
            }
        }
        List<SkillMatcher.Mention> adjacent = profile.adjacent().skills().stream()
                .map(mentioned::get)
                .filter(Objects::nonNull)
                .toList();
        for (SkillMatcher.Mention mention : adjacent) {
            terms.add(new Term(
                    Term.Kind.ADJACENT,
                    mention.skill(),
                    name(mention.skill()),
                    profile.adjacent().points(),
                    evidence(mention)));
        }
        int counted = Math.min(adjacent.size(), profile.adjacent().cap());
        if (adjacent.size() > counted) {
            // The cap is a term of its own, so a long description is seen to be capped (ADR-0010 §2).
            terms.add(new Term(
                    Term.Kind.CAP,
                    "adjacent-cap",
                    adjacent.size() + " adjacent found, " + counted + " counted",
                    -(adjacent.size() - counted) * profile.adjacent().points(),
                    Map.of("found", String.valueOf(adjacent.size()), "counted", String.valueOf(counted))));
        }
        for (ScoringProfile.Term bonus : profile.bonuses()) {
            holds(bonus, interpretation, mentioned)
                    .ifPresent(evidence ->
                            terms.add(new Term(Term.Kind.BONUS, bonus.key(), label(bonus), bonus.points(), evidence)));
        }
        for (ScoringProfile.Term penalty : profile.penalties()) {
            holds(penalty, interpretation, mentioned)
                    .ifPresent(evidence -> terms.add(
                            new Term(Term.Kind.PENALTY, penalty.key(), label(penalty), -penalty.points(), evidence)));
        }
        return Score.scored(terms);
    }

    // The gate first, then the exclusions, each through a derived attribute and never through a word (ADR-0010 §1).
    private static Optional<String> exclusion(ScoringProfile profile, Interpretation interpretation) {
        String stack = interpretation.effective(Attribute.ROLE_STACK);
        if (known(stack)
                && profile.gate().roleStacks().stream()
                        .noneMatch(gate -> lower(gate).equals(stack))) {
            return Optional.of("outside the gate: " + stack + " stack");
        }
        ScoringProfile.Exclusions exclusions = profile.exclusions();
        String seniority = interpretation.effective(Attribute.SENIORITY);
        if (known(seniority)
                && exclusions.seniorityBelow() != null
                && Seniority.valueOf(seniority.toUpperCase(Locale.ROOT)).compareTo(exclusions.seniorityBelow()) < 0) {
            return Optional.of("level " + seniority + ", below " + lower(exclusions.seniorityBelow()));
        }
        String family = interpretation.effective(Attribute.ROLE_FAMILY);
        if (known(family)
                && exclusions.roleFamilies().stream().map(Scorer::lower).anyMatch(family::equals)) {
            return Optional.of("role family " + family);
        }
        if (known(stack) && exclusions.roleStacks().stream().map(Scorer::lower).anyMatch(stack::equals)) {
            return Optional.of(stack + " stack");
        }
        Set<String> languages = Set.copyOf(interpretation.values(Attribute.LANGUAGE_REQUIREMENT));
        Optional<String> language = exclusions.requiredLanguages().stream()
                .filter(languages::contains)
                .findFirst();
        return language.map(code -> "requires the " + code + " language");
    }

    private Optional<Map<String, String>> holds(
            ScoringProfile.Term term, Interpretation interpretation, Map<String, SkillMatcher.Mention> mentioned) {
        if (term.skill() != null) {
            return Optional.ofNullable(mentioned.get(term.skill())).map(Scorer::evidence);
        }
        if (term.skillCategory() != null) {
            List<String> members = dictionary.categories().stream()
                    .filter(category -> category.key().equals(term.skillCategory()))
                    .flatMap(category -> category.skills().stream())
                    .filter(mentioned::containsKey)
                    .toList();
            return members.isEmpty() ? Optional.empty() : Optional.of(Map.of("skills", String.join(", ", members)));
        }
        if (term.city() != null) {
            return interpretation.values(Attribute.CITY).contains(term.city())
                    ? Optional.of(Map.of("city", term.city()))
                    : Optional.empty();
        }
        if (term.country() != null) {
            return interpretation.values(Attribute.COUNTRY).contains(term.country())
                    ? Optional.of(Map.of("country", term.country()))
                    : Optional.empty();
        }
        if (term.remoteScope() != null) {
            return interpretation.values(Attribute.REMOTE_SCOPE).contains(term.remoteScope())
                    ? Optional.of(Map.of("remote scope", term.remoteScope()))
                    : Optional.empty();
        }
        Attribute attribute;
        String wanted;
        if (term.seniority() != null) {
            attribute = Attribute.SENIORITY;
            wanted = lower(term.seniority());
        } else if (term.employmentType() != null) {
            attribute = Attribute.EMPLOYMENT_TYPE;
            wanted = lower(term.employmentType());
        } else if (term.workArrangement() != null) {
            attribute = Attribute.WORK_ARRANGEMENT;
            wanted = lower(term.workArrangement());
        } else {
            attribute = Attribute.ROLE_FAMILY;
            wanted = lower(Objects.requireNonNull(term.roleFamily(), "role family"));
        }
        return interpretation.effective(attribute).equals(wanted)
                ? Optional.of(Map.of(attribute.column(), wanted))
                : Optional.empty();
    }

    private String name(String skill) {
        return dictionary.skills().stream()
                .filter(candidate -> candidate.key().equals(skill))
                .map(SkillDictionary.Skill::name)
                .findFirst()
                .orElse(skill);
    }

    private static Map<String, String> evidence(SkillMatcher.Mention mention) {
        return Map.of("alias", mention.alias(), "in", mention.inTitle() ? "title" : "description");
    }

    private static String label(ScoringProfile.Term term) {
        return term.key().replace('-', ' ');
    }

    private static boolean known(String value) {
        return !value.equals(Interpretation.UNKNOWN);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
