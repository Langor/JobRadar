package dev.jobradar.radar.interpretation;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The attribute rules of rules/attributes.yml (ADR-0018): the words and provider values each derived attribute is
 * read from. Lists are configuration and the rules that use them are code (ADR-0010); a rule set that exists is
 * consistent, and every word is folded — lower case, no diacritics — the way the text it is matched against is.
 */
public record AttributeRules(
        List<Place> places,
        List<CountryNames> countries,
        List<Region> regions,
        SeniorityRules seniority,
        List<FamilyWords> roleFamilies,
        List<String> engineeringWords,
        List<StackWords> roleStacks,
        List<RoleStack> frontendStacks,
        DescriptionStack descriptionStack,
        ArrangementRules workArrangements,
        EmploymentRules employmentTypes,
        LanguageRules languages) {

    public AttributeRules {
        places = List.copyOf(places);
        Set<String> keys = new HashSet<>();
        places.forEach(place -> {
            if (!keys.add(place.key())) {
                throw new IllegalArgumentException("Place " + place.key() + " is defined twice");
            }
        });
        countries = List.copyOf(countries);
        regions = List.copyOf(regions);
        Objects.requireNonNull(seniority, "seniority");
        roleFamilies = List.copyOf(roleFamilies);
        engineeringWords = List.copyOf(folded(engineeringWords));
        roleStacks = List.copyOf(roleStacks);
        frontendStacks = List.copyOf(frontendStacks);
        Objects.requireNonNull(descriptionStack, "description-stack");
        Objects.requireNonNull(workArrangements, "work-arrangements");
        Objects.requireNonNull(employmentTypes, "employment-types");
        Objects.requireNonNull(languages, "languages");
    }

    /** A city, the country it is in, and the ways postings write it. */
    public record Place(String key, String country, List<String> names) {

        public Place {
            Names.requireKey("A place key", key);
            Names.requireCountry(country);
            names = List.copyOf(folded(names));
        }
    }

    public record CountryNames(String code, List<String> names) {

        public CountryNames {
            Names.requireCountry(code);
            names = List.copyOf(folded(names));
        }
    }

    /**
     * Where a remote vacancy may be taken from.
     *
     * @param openToAll a region that covers every country, such as "worldwide"
     * @param countries the countries of interest the region contains
     */
    public record Region(String key, Boolean openToAll, List<String> countries, List<String> names) {

        public Region {
            Names.requireKey("A region key", key);
            openToAll = Boolean.TRUE.equals(openToAll);
            countries = countries == null
                    ? List.of()
                    : List.copyOf(countries.stream().map(Names::requireCountry).toList());
            names = List.copyOf(folded(names));
        }
    }

    public record SeniorityRules(
            List<LevelWords> levels, List<Absorbed> absorbed, List<LevelValue> providerValues, List<Years> years) {

        public SeniorityRules {
            levels = List.copyOf(levels);
            absorbed = absorbed == null ? List.of() : List.copyOf(absorbed);
            providerValues = providerValues == null ? List.of() : List.copyOf(providerValues);
            years = years == null ? List.of() : List.copyOf(years);
        }
    }

    public record LevelWords(Seniority level, List<String> words) {

        public LevelWords {
            Objects.requireNonNull(level, "level");
            words = List.copyOf(folded(words));
        }
    }

    /** Two levels in one title that read as one: a senior architect is an architect. */
    public record Absorbed(List<Seniority> pair, Seniority level) {

        public Absorbed {
            pair = List.copyOf(pair);
            if (pair.size() != 2) {
                throw new IllegalArgumentException("An absorbed pair names two levels, was " + pair);
            }
            Objects.requireNonNull(level, "level");
        }
    }

    public record LevelValue(String value, Seniority level) {

        public LevelValue {
            value = fold(value);
            Objects.requireNonNull(level, "level");
        }
    }

    public record Years(int from, int to, Seniority level) {

        public Years {
            if (from < 0 || to < from) {
                throw new IllegalArgumentException(
                        "Years run from a number up to a larger one, was " + from + "-" + to);
            }
            Objects.requireNonNull(level, "level");
        }
    }

    public record FamilyWords(RoleFamily family, List<String> words) {

        public FamilyWords {
            Objects.requireNonNull(family, "family");
            words = List.copyOf(folded(words));
        }
    }

    public record StackWords(RoleStack stack, List<String> words) {

        public StackWords {
            Objects.requireNonNull(stack, "stack");
            words = List.copyOf(folded(words));
        }
    }

    /** When a description, with no stack in the title, names one stack clearly enough to read it from. */
    public record DescriptionStack(int minimumMentions, int dominance) {

        public DescriptionStack {
            if (minimumMentions < 1 || dominance < 1) {
                throw new IllegalArgumentException("A description stack needs positive thresholds");
            }
        }
    }

    public record ArrangementRules(
            List<ArrangementValue> providerValues,
            List<ArrangementWords> placeWords,
            List<ArrangementWords> descriptionPhrases) {

        public ArrangementRules {
            providerValues = List.copyOf(providerValues);
            placeWords = List.copyOf(placeWords);
            descriptionPhrases = List.copyOf(descriptionPhrases);
        }
    }

    public record ArrangementValue(String value, WorkArrangement arrangement) {

        public ArrangementValue {
            value = fold(value);
            Objects.requireNonNull(arrangement, "arrangement");
        }
    }

    public record ArrangementWords(WorkArrangement arrangement, List<String> words) {

        public ArrangementWords {
            Objects.requireNonNull(arrangement, "arrangement");
            words = List.copyOf(folded(words));
        }
    }

    public record EmploymentRules(List<EmploymentValue> providerValues, List<EmploymentWords> phrases) {

        public EmploymentRules {
            providerValues = List.copyOf(providerValues);
            phrases = List.copyOf(phrases);
        }
    }

    public record EmploymentValue(String value, EmploymentType type) {

        public EmploymentValue {
            value = fold(value);
            Objects.requireNonNull(type, "type");
        }
    }

    public record EmploymentWords(EmploymentType type, List<String> words) {

        public EmploymentWords {
            Objects.requireNonNull(type, "type");
            words = List.copyOf(folded(words));
        }
    }

    public record LanguageRules(
            List<LanguageNames> names, List<String> requiredBefore, List<String> requiredAfter, List<String> optional) {

        public LanguageRules {
            names = List.copyOf(names);
            requiredBefore = List.copyOf(folded(requiredBefore));
            requiredAfter = List.copyOf(folded(requiredAfter));
            optional = List.copyOf(folded(optional));
        }
    }

    public record LanguageNames(String code, List<String> names) {

        public LanguageNames {
            Names.requireLanguage(code);
            names = List.copyOf(folded(names));
        }
    }

    private static List<String> folded(List<String> words) {
        if (words == null || words.isEmpty()) {
            throw new IllegalArgumentException("A list of words cannot be empty");
        }
        return words.stream().map(AttributeRules::fold).distinct().toList();
    }

    private static String fold(String word) {
        String folded = Text.fold(Objects.requireNonNull(word, "word"));
        if (folded.isBlank()) {
            throw new IllegalArgumentException("A blank word in the attribute rules");
        }
        return folded;
    }
}
