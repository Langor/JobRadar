package dev.jobradar.radar.interpretation;

import dev.jobradar.radar.interpretation.Interpretation.Attribute;
import dev.jobradar.radar.interpretation.Interpretation.Derived;
import dev.jobradar.radar.interpretation.Interpretation.Provenance;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Derives a posting's attributes by the attribute rules (ADR-0018). Each source a rule reads — the provider's field,
 * the title, the locations, the description — gives a candidate with its provenance and confidence; the attribute's
 * precedence picks the effective one, and every candidate is kept, so a conflict is visible rather than resolved
 * silently. Contradictory words give unknown, and so does silence: unknown never excludes, it asks for a human look
 * (invariant 4). Words are matched on boundaries only (invariant 12).
 */
public class Interpreter {

    private static final Pattern YEARS = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(\\d{1,2})\\s*\\+?\\s*(?:-\\s*\\d{1,2}\\s*)?\\+?\\s*(?:years|yrs)(?![\\p{L}\\p{N}])");
    private static final Pattern SENTENCES = Pattern.compile("[.;!?\\n]+");
    private static final Set<RoleStack> NOT_A_STACK = EnumSet.of(RoleStack.OTHER, RoleStack.UNKNOWN);

    private final AttributeRules rules;
    private final SkillMatcher skills;
    private final Map<String, Pattern> places = new LinkedHashMap<>();
    private final Map<String, String> placeCountry = new HashMap<>();
    private final Map<String, String> countryByName = new HashMap<>();
    private final Pattern countryNames;
    private final Map<String, Pattern> regions = new LinkedHashMap<>();
    private final Map<Seniority, Pattern> levels = new EnumMap<>(Seniority.class);
    private final List<Map.Entry<RoleFamily, Pattern>> families = new ArrayList<>();
    private final Pattern engineering;
    private final Map<RoleStack, Pattern> stacks = new EnumMap<>(RoleStack.class);
    private final Map<WorkArrangement, Pattern> arrangementWords = new EnumMap<>(WorkArrangement.class);
    private final Map<WorkArrangement, Pattern> arrangementPhrases = new EnumMap<>(WorkArrangement.class);
    private final Map<EmploymentType, Pattern> employmentPhrases = new EnumMap<>(EmploymentType.class);
    private final Map<String, String> languageByName = new HashMap<>();
    private final Pattern languageNames;
    private final Pattern requiredBefore;
    private final Pattern requiredAfter;
    private final Pattern optional;

    public Interpreter(AttributeRules rules, SkillDictionary dictionary) {
        this.rules = rules;
        this.skills = new SkillMatcher(dictionary);
        for (AttributeRules.Place place : rules.places()) {
            places.put(place.key(), Text.anyOf(place.names()));
            placeCountry.put(place.key(), place.country());
        }
        // Countries by their English names only: three-letter codes are too often words — "and" is Andorra's. The
        // codes worth reading, such as ROU, are listed in the rules.
        for (String code : Locale.getISOCountries()) {
            countryByName.put(Text.fold(Locale.of("", code).getDisplayCountry(Locale.ENGLISH)), code);
        }
        rules.countries().forEach(country -> country.names().forEach(name -> countryByName.put(name, country.code())));
        countryNames = Text.anyOf(countryByName.keySet());
        rules.regions().forEach(region -> regions.put(region.key(), Text.anyOf(region.names())));
        rules.seniority().levels().forEach(level -> levels.put(level.level(), Text.anyOf(level.words())));
        rules.roleFamilies().forEach(family -> families.add(Map.entry(family.family(), Text.anyOf(family.words()))));
        engineering = Text.anyOf(rules.engineeringWords());
        rules.roleStacks().forEach(stack -> stacks.put(stack.stack(), Text.anyOf(stack.words())));
        rules.workArrangements()
                .placeWords()
                .forEach(words -> arrangementWords.put(words.arrangement(), Text.anyOf(words.words())));
        rules.workArrangements()
                .descriptionPhrases()
                .forEach(words -> arrangementPhrases.put(words.arrangement(), Text.anyOf(words.words())));
        rules.employmentTypes()
                .phrases()
                .forEach(words -> employmentPhrases.put(words.type(), Text.anyOf(words.words())));
        rules.languages()
                .names()
                .forEach(language -> language.names().forEach(name -> languageByName.put(name, language.code())));
        languageNames = Text.anyOf(languageByName.keySet());
        requiredBefore = Text.anyOf(rules.languages().requiredBefore());
        requiredAfter = Text.anyOf(rules.languages().requiredAfter());
        optional = Text.anyOf(rules.languages().optional());
    }

    public Interpretation interpret(PostingText posting) {
        String title = Text.fold(posting.title());
        String description = Text.fold(posting.description());
        String locations = Text.fold(String.join(" | ", posting.locations()));
        List<Derived> derived = new ArrayList<>();
        List<String> cities = cities(title, locations, derived);
        countries(posting, locations, cities, derived);
        WorkArrangement arrangement = workArrangement(posting, title, locations, description, derived);
        if (arrangement == WorkArrangement.REMOTE) {
            remoteScope(posting, title, locations, derived);
        }
        seniority(posting, title, description, derived);
        Map<RoleStack, Integer> described = stackMentions(description);
        RoleFamily family = roleFamily(title, described, derived);
        roleStack(title, described, family, derived);
        employmentType(posting, title, description, derived);
        languages(title, description, derived);
        return new Interpretation(derived, skills.mentions(posting.title(), posting.description()));
    }

    private List<String> cities(String title, String locations, List<Derived> derived) {
        List<String> found = matchingPlaces(locations);
        Provenance provenance = Provenance.PROVIDER_FIELD;
        String where = "location";
        if (found.isEmpty()) {
            found = matchingPlaces(title);
            provenance = Provenance.TEXT_INFERENCE;
            where = "title";
        }
        for (String city : found) {
            derived.add(new Derived(Attribute.CITY, city, provenance, true, Map.of("in", where), true));
        }
        return found;
    }

    private List<String> matchingPlaces(String text) {
        List<String> found = new ArrayList<>();
        places.forEach((key, pattern) -> {
            if (pattern.matcher(text).find()) {
                found.add(key);
            }
        });
        return found;
    }

    private void countries(PostingText posting, String locations, List<String> cities, List<Derived> derived) {
        Set<String> seen = new LinkedHashSet<>();
        posting.country().ifPresent(code -> {
            if (seen.add(code)) {
                derived.add(new Derived(
                        Attribute.COUNTRY, code, Provenance.PROVIDER_FIELD, true, Map.of("in", "country field"), true));
            }
        });
        for (Text.Found name : Text.all(countryNames, locations)) {
            String code = countryByName.get(name.word());
            if (code != null && seen.add(code)) {
                derived.add(new Derived(
                        Attribute.COUNTRY,
                        code,
                        Provenance.PROVIDER_FIELD,
                        true,
                        Map.of("in", "location", "found", name.word()),
                        true));
            }
        }
        // With no place in the locations, the title may name one, as in "Java Developer - Hong Kong, Hong Kong".
        if (seen.isEmpty()) {
            for (Text.Found name : Text.all(countryNames, Text.fold(posting.title()))) {
                String code = countryByName.get(name.word());
                if (code != null && seen.add(code)) {
                    derived.add(new Derived(
                            Attribute.COUNTRY,
                            code,
                            Provenance.TEXT_INFERENCE,
                            false,
                            Map.of("in", "title", "found", name.word()),
                            true));
                }
            }
        }
        for (String city : cities) {
            String code = placeCountry.get(city);
            if (seen.add(code)) {
                derived.add(new Derived(
                        Attribute.COUNTRY,
                        code,
                        Provenance.TEXT_INFERENCE,
                        true,
                        Map.of("in", "city", "found", city),
                        true));
            }
        }
    }

    private WorkArrangement workArrangement(
            PostingText posting, String title, String locations, String description, List<Derived> derived) {
        List<Derived> candidates = new ArrayList<>();
        posting.field("workplace")
                .flatMap(this::arrangementOf)
                .ifPresent(value -> candidates.add(new Derived(
                        Attribute.WORK_ARRANGEMENT,
                        lower(value),
                        Provenance.PROVIDER_FIELD,
                        true,
                        Map.of(
                                "in",
                                "provider field",
                                "found",
                                posting.field("workplace").orElseThrow()),
                        false)));
        single(arrangementWords, title + " | " + locations)
                .ifPresent(found -> candidates.add(new Derived(
                        Attribute.WORK_ARRANGEMENT,
                        lower(found.getKey()),
                        Provenance.TEXT_INFERENCE,
                        true,
                        Map.of("in", "title or location", "found", found.getValue()),
                        false)));
        single(arrangementPhrases, description)
                .ifPresent(found -> candidates.add(new Derived(
                        Attribute.WORK_ARRANGEMENT,
                        lower(found.getKey()),
                        Provenance.TEXT_INFERENCE,
                        false,
                        Map.of("in", "description", "found", found.getValue()),
                        false)));
        Derived effective = settle(Attribute.WORK_ARRANGEMENT, candidates, derived);
        return WorkArrangement.valueOf(effective.value().toUpperCase(Locale.ROOT));
    }

    private Optional<WorkArrangement> arrangementOf(String value) {
        String folded = Text.fold(value).replace('_', ' ');
        return rules.workArrangements().providerValues().stream()
                .filter(known -> known.value().equals(folded))
                .map(AttributeRules.ArrangementValue::arrangement)
                .findFirst()
                .or(() -> single(arrangementWords, folded).map(Map.Entry::getKey));
    }

    private void remoteScope(PostingText posting, String title, String locations, List<Derived> derived) {
        String field = posting.field("remote_scope").map(Text::fold).orElse("");
        Set<String> scope = new LinkedHashSet<>();
        String where = field.isEmpty() ? "title or location" : "provider field";
        String text = field.isEmpty() ? title + " | " + locations : field;
        // A region is kept by its name and by the countries it opens the posting to, so "EMEA" reads as open to
        // Romania without the reader knowing what EMEA covers.
        for (AttributeRules.Region region : rules.regions()) {
            if (regions.get(region.key()).matcher(text).find()) {
                scope.add(region.key());
                scope.addAll(region.countries());
            }
        }
        for (Text.Found name : Text.all(countryNames, text)) {
            Optional.ofNullable(countryByName.get(name.word())).ifPresent(scope::add);
        }
        Provenance provenance = field.isEmpty() ? Provenance.TEXT_INFERENCE : Provenance.PROVIDER_FIELD;
        for (String value : scope) {
            derived.add(new Derived(Attribute.REMOTE_SCOPE, value, provenance, true, Map.of("in", where), true));
        }
        if (scope.isEmpty()) {
            derived.add(new Derived(
                    Attribute.REMOTE_SCOPE,
                    Interpretation.UNKNOWN,
                    Provenance.TEXT_INFERENCE,
                    false,
                    Map.of("reason", "remote, and nothing says from where"),
                    true));
        }
    }

    private void seniority(PostingText posting, String title, String description, List<Derived> derived) {
        List<Derived> candidates = new ArrayList<>();
        Set<Seniority> named = EnumSet.noneOf(Seniority.class);
        List<String> words = new ArrayList<>();
        levels.forEach((level, pattern) -> Text.first(pattern, title).ifPresent(word -> {
            named.add(level);
            words.add(word);
        }));
        if (!named.isEmpty()) {
            Seniority level = resolve(named);
            candidates.add(new Derived(
                    Attribute.SENIORITY,
                    lower(level),
                    Provenance.TEXT_INFERENCE,
                    level != Seniority.UNKNOWN,
                    Map.of("in", "title", "found", String.join(", ", words)),
                    false));
        }
        posting.field("seniority")
                .ifPresent(value -> rules.seniority().providerValues().stream()
                        .filter(known -> known.value().equals(Text.fold(value)))
                        .findFirst()
                        .ifPresent(known -> candidates.add(new Derived(
                                Attribute.SENIORITY,
                                lower(known.level()),
                                Provenance.PROVIDER_FIELD,
                                true,
                                Map.of("in", "provider field", "found", value),
                                false))));
        yearsAsked(description)
                .ifPresent(years -> rules.seniority().years().stream()
                        .filter(range -> years >= range.from() && years <= range.to())
                        .findFirst()
                        .ifPresent(range -> candidates.add(new Derived(
                                Attribute.SENIORITY,
                                lower(range.level()),
                                Provenance.TEXT_INFERENCE,
                                false,
                                Map.of("in", "description", "found", years + " years of experience"),
                                false))));
        settle(Attribute.SENIORITY, candidates, derived);
    }

    // Two levels are one when the rules say one absorbs the other; any other combination contradicts itself.
    private Seniority resolve(Set<Seniority> named) {
        if (named.size() == 1) {
            return named.iterator().next();
        }
        if (named.size() == 2) {
            for (AttributeRules.Absorbed absorbed : rules.seniority().absorbed()) {
                if (named.containsAll(absorbed.pair())) {
                    return absorbed.level();
                }
            }
        }
        return Seniority.UNKNOWN;
    }

    private static Optional<Integer> yearsAsked(String description) {
        Matcher matcher = YEARS.matcher(description);
        int most = -1;
        while (matcher.find()) {
            most = Math.max(most, Integer.parseInt(matcher.group(1)));
        }
        return most >= 0 ? Optional.of(most) : Optional.empty();
    }

    private Map<RoleStack, Integer> stackMentions(String text) {
        Map<RoleStack, Integer> counts = new EnumMap<>(RoleStack.class);
        stacks.forEach((stack, pattern) -> {
            int count = Text.all(pattern, text).size();
            if (count > 0) {
                counts.put(stack, count);
            }
        });
        return counts;
    }

    private RoleFamily roleFamily(String title, Map<RoleStack, Integer> described, List<Derived> derived) {
        List<Derived> candidates = new ArrayList<>();
        for (Map.Entry<RoleFamily, Pattern> family : families) {
            Optional<String> word = Text.first(family.getValue(), title);
            if (word.isPresent()) {
                candidates.add(new Derived(
                        Attribute.ROLE_FAMILY,
                        lower(family.getKey()),
                        Provenance.TEXT_INFERENCE,
                        true,
                        Map.of("in", "title", "found", word.get()),
                        false));
                break;
            }
        }
        Set<RoleStack> titled = stackMentions(title).keySet();
        boolean backend =
                titled.stream().anyMatch(stack -> !rules.frontendStacks().contains(stack));
        boolean frontend = titled.stream().anyMatch(rules.frontendStacks()::contains);
        if (backend) {
            candidates.add(new Derived(
                    Attribute.ROLE_FAMILY,
                    lower(frontend ? RoleFamily.FULLSTACK : RoleFamily.BACKEND),
                    Provenance.TEXT_INFERENCE,
                    true,
                    Map.of("in", "title", "found", "stack " + titled),
                    false));
        }
        if (!engineering.matcher(title).find() && titled.isEmpty()) {
            candidates.add(new Derived(
                    Attribute.ROLE_FAMILY,
                    lower(RoleFamily.OTHER),
                    Provenance.TEXT_INFERENCE,
                    false,
                    Map.of("in", "title", "reason", "not an engineering title"),
                    false));
        }
        dominant(described)
                .filter(stack -> !rules.frontendStacks().contains(stack))
                .ifPresent(stack -> candidates.add(new Derived(
                        Attribute.ROLE_FAMILY,
                        lower(RoleFamily.BACKEND),
                        Provenance.TEXT_INFERENCE,
                        false,
                        Map.of("in", "description", "found", "mostly " + lower(stack)),
                        false)));
        Derived effective = settle(Attribute.ROLE_FAMILY, candidates, derived);
        return RoleFamily.valueOf(effective.value().toUpperCase(Locale.ROOT));
    }

    private void roleStack(String title, Map<RoleStack, Integer> described, RoleFamily family, List<Derived> derived) {
        List<Derived> candidates = new ArrayList<>();
        Set<RoleStack> titled = EnumSet.noneOf(RoleStack.class);
        titled.addAll(stackMentions(title).keySet());
        if (titled.stream().anyMatch(stack -> !rules.frontendStacks().contains(stack))) {
            titled.removeAll(rules.frontendStacks());
        }
        if (titled.size() == 1) {
            candidates.add(new Derived(
                    Attribute.ROLE_STACK,
                    lower(titled.iterator().next()),
                    Provenance.TEXT_INFERENCE,
                    true,
                    Map.of("in", "title"),
                    false));
        } else if (titled.size() > 1) {
            candidates.add(new Derived(
                    Attribute.ROLE_STACK,
                    Interpretation.UNKNOWN,
                    Provenance.TEXT_INFERENCE,
                    false,
                    Map.of("in", "title", "reason", "several stacks: " + titled),
                    false));
        }
        dominant(described)
                .ifPresent(stack -> candidates.add(new Derived(
                        Attribute.ROLE_STACK,
                        lower(stack),
                        Provenance.TEXT_INFERENCE,
                        false,
                        Map.of("in", "description", "found", described.toString()),
                        false)));
        if (family == RoleFamily.OTHER) {
            candidates.add(new Derived(
                    Attribute.ROLE_STACK,
                    lower(RoleStack.OTHER),
                    Provenance.TEXT_INFERENCE,
                    false,
                    Map.of("reason", "not an engineering role"),
                    false));
        }
        settle(Attribute.ROLE_STACK, candidates, derived);
    }

    // The one stack a description is clearly written in: mentioned often enough, and far more than any other.
    private Optional<RoleStack> dominant(Map<RoleStack, Integer> counts) {
        List<Map.Entry<RoleStack, Integer>> ranked = counts.entrySet().stream()
                .filter(entry -> !NOT_A_STACK.contains(entry.getKey()))
                .sorted(Map.Entry.<RoleStack, Integer>comparingByValue().reversed())
                .toList();
        if (ranked.isEmpty()
                || ranked.getFirst().getValue() < rules.descriptionStack().minimumMentions()) {
            return Optional.empty();
        }
        int second = ranked.size() > 1 ? ranked.get(1).getValue() : 0;
        return ranked.getFirst().getValue() >= rules.descriptionStack().dominance() * second
                ? Optional.of(ranked.getFirst().getKey())
                : Optional.empty();
    }

    private void employmentType(PostingText posting, String title, String description, List<Derived> derived) {
        List<Derived> candidates = new ArrayList<>();
        single(employmentPhrases, title)
                .ifPresent(found -> candidates.add(new Derived(
                        Attribute.EMPLOYMENT_TYPE,
                        lower(found.getKey()),
                        Provenance.TEXT_INFERENCE,
                        true,
                        Map.of("in", "title", "found", found.getValue()),
                        false)));
        // A fixed term stated in the text outranks a provider's full-time: one ATS says FULL_TIME for a twelve-month
        // contract (ADR-0018 §1).
        Optional<Map.Entry<EmploymentType, String>> inText = single(employmentPhrases, description);
        inText.filter(found -> found.getKey() == EmploymentType.FIXED_TERM)
                .ifPresent(found -> candidates.add(new Derived(
                        Attribute.EMPLOYMENT_TYPE,
                        lower(found.getKey()),
                        Provenance.TEXT_INFERENCE,
                        true,
                        Map.of("in", "description", "found", found.getValue()),
                        false)));
        posting.field("employment_type").ifPresent(value -> {
            String folded = Text.fold(value).replace('_', ' ');
            rules.employmentTypes().providerValues().stream()
                    .filter(known -> known.value().replace('_', ' ').equals(folded)
                            || known.value().replace('-', ' ').equals(folded.replace('-', ' ')))
                    .findFirst()
                    .ifPresent(known -> candidates.add(new Derived(
                            Attribute.EMPLOYMENT_TYPE,
                            lower(known.type()),
                            Provenance.PROVIDER_FIELD,
                            true,
                            Map.of("in", "provider field", "found", value),
                            false)));
        });
        inText.filter(found -> found.getKey() != EmploymentType.FIXED_TERM)
                .ifPresent(found -> candidates.add(new Derived(
                        Attribute.EMPLOYMENT_TYPE,
                        lower(found.getKey()),
                        Provenance.TEXT_INFERENCE,
                        false,
                        Map.of("in", "description", "found", found.getValue()),
                        false)));
        settle(Attribute.EMPLOYMENT_TYPE, candidates, derived);
    }

    private void languages(String title, String description, List<Derived> derived) {
        Set<String> required = new LinkedHashSet<>();
        for (Text.Found name : Text.all(languageNames, title)) {
            String code = languageByName.get(name.word());
            if (required.add(code)) {
                derived.add(new Derived(
                        Attribute.LANGUAGE_REQUIREMENT,
                        code,
                        Provenance.TEXT_INFERENCE,
                        true,
                        Map.of("in", "title", "found", name.word()),
                        true));
            }
        }
        for (String sentence : SENTENCES.split(description)) {
            if (optional.matcher(sentence).find()) {
                continue;
            }
            for (Text.Found name : Text.all(languageNames, sentence)) {
                String before = sentence.substring(Math.max(0, name.start() - 40), name.start());
                String after = sentence.substring(name.end(), Math.min(sentence.length(), name.end() + 40));
                String code = languageByName.get(name.word());
                if ((requiredBefore.matcher(before).find()
                                || requiredAfter.matcher(after).find())
                        && required.add(code)) {
                    derived.add(new Derived(
                            Attribute.LANGUAGE_REQUIREMENT,
                            code,
                            Provenance.TEXT_INFERENCE,
                            false,
                            Map.of("in", "description", "found", (before + name.word() + after).strip()),
                            true));
                }
            }
        }
    }

    /**
     * Makes the first candidate that knows the value effective, in the order the candidates were added, which is
     * the attribute's precedence. A candidate that is itself unknown — a contradiction — wins too, since a
     * contradiction in the stronger source is not settled by a weaker one. Nothing at all is unknown.
     */
    private static Derived settle(Attribute attribute, List<Derived> candidates, List<Derived> derived) {
        if (candidates.isEmpty()) {
            Derived unknown = new Derived(
                    attribute,
                    Interpretation.UNKNOWN,
                    Provenance.TEXT_INFERENCE,
                    false,
                    Map.of("reason", "nothing in the posting says"),
                    true);
            derived.add(unknown);
            return unknown;
        }
        Derived effective = candidates.getFirst();
        Set<String> values = new LinkedHashSet<>();
        for (Derived candidate : candidates) {
            // radar.attribute keeps one row per value and provenance; a repeated one adds nothing.
            if (values.add(candidate.value() + "|" + candidate.provenance())) {
                derived.add(candidate.asEffective(candidate == effective));
            }
        }
        return effective;
    }

    private static <K> Optional<Map.Entry<K, String>> single(Map<K, Pattern> patterns, String text) {
        List<Map.Entry<K, String>> found = new ArrayList<>();
        patterns.forEach(
                (key, pattern) -> Text.first(pattern, text).ifPresent(word -> found.add(Map.entry(key, word))));
        return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty();
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
