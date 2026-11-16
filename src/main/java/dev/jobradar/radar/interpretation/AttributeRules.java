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
        RemoteScopeCues remoteScopeCues,
        SeniorityRules seniority,
        List<FamilyWords> roleFamilies,
        List<RoleFamily> languageOutranks,
        List<String> engineeringWords,
        List<String> softwareTitles,
        List<StackWords> roleStacks,
        List<RoleStack> frontendStacks,
        DescriptionStack descriptionStack,
        ArrangementRules workArrangements,
        EmploymentRules employmentTypes,
        LanguageRules languages,
        WrittenIn writtenIn) {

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
        Objects.requireNonNull(remoteScopeCues, "remote-scope-cues");
        Objects.requireNonNull(seniority, "seniority");
        roleFamilies = List.copyOf(roleFamilies);
        languageOutranks = List.copyOf(languageOutranks);
        engineeringWords = List.copyOf(folded(engineeringWords));
        softwareTitles = List.copyOf(folded(softwareTitles));
        roleStacks = List.copyOf(roleStacks);
        frontendStacks = List.copyOf(frontendStacks);
        Objects.requireNonNull(descriptionStack, "description-stack");
        Objects.requireNonNull(workArrangements, "work-arrangements");
        Objects.requireNonNull(employmentTypes, "employment-types");
        Objects.requireNonNull(languages, "languages");
        Objects.requireNonNull(writtenIn, "written-in");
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

    /**
     * The words beside which a region or country in a description says where a remote posting may be taken from.
     *
     * @param before words right before the place, such as "remote from" or "based in"
     * @param after words right after it, such as "only"
     * @param notReach words of a sentence that speaks of who may not apply or must move, whose places are not read
     * @param countries names of countries read only beside these words and only as written, being ordinary words in
     *     lower case
     */
    public record RemoteScopeCues(
            List<String> before, List<String> after, List<String> notReach, List<WrittenCountryNames> countries) {

        public RemoteScopeCues {
            before = List.copyOf(folded(before));
            after = List.copyOf(folded(after));
            notReach = List.copyOf(folded(notReach));
            countries = countries == null ? List.of() : List.copyOf(countries);
        }
    }

    /** A country's names matched as written, such as "US", which in lower case is a pronoun. */
    public record WrittenCountryNames(String code, List<String> names) {

        public WrittenCountryNames {
            Names.requireCountry(code);
            if (names == null || names.isEmpty() || names.stream().anyMatch(name -> name == null || name.isBlank())) {
                throw new IllegalArgumentException("Country " + code + " needs names that are not blank");
            }
            names = List.copyOf(names.stream().map(String::strip).toList());
        }
    }

    /**
     * Levels from the title, the provider and the description.
     *
     * @param years the level the years of experience asked for read as, counted only in a sentence that names
     *     experience, so "nearly 80 years of history" is not an experience requirement
     */
    public record SeniorityRules(
            List<LevelWords> levels,
            List<Absorbed> absorbed,
            List<LevelValue> providerValues,
            List<Years> years,
            List<String> experienceWords) {

        public SeniorityRules {
            levels = List.copyOf(levels);
            absorbed = absorbed == null ? List.of() : List.copyOf(absorbed);
            providerValues = providerValues == null ? List.of() : List.copyOf(providerValues);
            years = years == null ? List.of() : List.copyOf(years);
            experienceWords = List.copyOf(folded(experienceWords));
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

    /**
     * A role stack: the words a title names it by, and the dictionary category of the skills a posting built in it
     * asks for.
     *
     * @param skills a category of the skill dictionary, or none for a stack the dictionary does not describe
     */
    public record StackWords(RoleStack stack, List<String> words, String skills) {

        public StackWords {
            Objects.requireNonNull(stack, "stack");
            words = List.copyOf(folded(words));
            if (skills != null) {
                Names.requireKey("A stack's skill category", skills);
            }
        }
    }

    /**
     * When a posting, with no stack in the title, asks for the skills of one stack clearly enough to read it from:
     * at least this many different skills of it, and this many times as many as of any other. A stack whose skills
     * are the only ones a posting names is read from any number of them, since several stacks have one skill only.
     */
    public record DescriptionStack(int minimumSkills, int dominance) {

        public DescriptionStack {
            if (minimumSkills < 1 || dominance < 1) {
                throw new IllegalArgumentException("A description stack needs positive thresholds");
            }
        }
    }

    /**
     * The words and fields an arrangement is read from, and which of them wins.
     *
     * @param notArrangements phrases of a description that use an arrangement's words for something else, such as
     *     "hybrid cloud", read as if absent
     * @param precedence the order the evidence is taken in, first wins (ADR-0018 addendum of 2026-10-05)
     */
    public record ArrangementRules(
            List<ArrangementValue> providerValues,
            List<ArrangementWords> placeWords,
            List<ArrangementWords> descriptionPhrases,
            List<String> notArrangements,
            ArrangementPrecedence precedence) {

        public ArrangementRules {
            providerValues = List.copyOf(providerValues);
            placeWords = List.copyOf(placeWords);
            descriptionPhrases = List.copyOf(descriptionPhrases);
            notArrangements = List.copyOf(folded(notArrangements == null ? List.of() : notArrangements));
            Objects.requireNonNull(precedence, "precedence");
        }
    }

    /**
     * The order an arrangement's evidence is taken in: on an employer's own board, and on a board of many employers
     * whose field says what such boards say by default, rather than the posting's word.
     *
     * @param manyEmployersDefault what a board of many employers states for a posting that says nothing; its field
     *     saying anything else is taken in the employer's order
     */
    public record ArrangementPrecedence(
            List<ArrangementSource> employer,
            List<ArrangementSource> manyEmployers,
            WorkArrangement manyEmployersDefault) {

        public ArrangementPrecedence {
            employer = List.copyOf(complete(employer, "employer"));
            manyEmployers = List.copyOf(complete(manyEmployers, "many-employers"));
            Objects.requireNonNull(manyEmployersDefault, "many-employers-default");
        }

        private static List<ArrangementSource> complete(List<ArrangementSource> order, String name) {
            Objects.requireNonNull(order, name);
            if (order.size() != ArrangementSource.values().length
                    || !order.containsAll(List.of(ArrangementSource.values()))) {
                throw new IllegalArgumentException(
                        "The arrangement precedence " + name + " names title, field and description once each");
            }
            return order;
        }
    }

    /** Where an arrangement is read from. */
    public enum ArrangementSource {
        /** The title, or a location, such as "Remote Romania". */
        TITLE,
        /** The field a provider structures. */
        FIELD,
        /** A phrase of the description. */
        DESCRIPTION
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

    /**
     * The language a description is written in, from the share of its words that are a language's commonest
     * function words. All shares are whole percentages.
     *
     * @param minimumWords fewer words than this are too few to tell
     * @param share the least share of the leading language
     * @param lead how much more the leading language must have than the next, as a percentage of the next's share
     * @param partly the share of words that makes a text partly in a language
     * @param partlyIn the languages a text partly in is never written in another alone, counted by the words only
     *     they use: a posting in English or Russian beside another language is not set apart for the other
     */
    public record WrittenIn(
            int minimumWords, int share, int lead, int partly, List<String> partlyIn, List<FunctionWords> languages) {

        public WrittenIn {
            if (minimumWords < 1 || share < 1 || lead < 100 || partly < 1) {
                throw new IllegalArgumentException("Written-in thresholds are positive, and the lead at least 100");
            }
            languages = List.copyOf(languages);
            Set<String> listed = new HashSet<>();
            languages.forEach(language -> listed.add(language.code()));
            partlyIn = List.copyOf(partlyIn == null ? List.of() : partlyIn);
            for (String code : partlyIn) {
                if (!listed.contains(Names.requireLanguage(code))) {
                    throw new IllegalArgumentException(
                            "Written-in reads a text partly in " + code + ", which has no function words");
                }
            }
        }
    }

    public record FunctionWords(String code, List<String> words) {

        public FunctionWords {
            Names.requireLanguage(code);
            words = List.copyOf(folded(words));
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
