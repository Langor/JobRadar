package dev.jobradar.radar.interpretation;

import dev.jobradar.radar.interpretation.Interpretation.Attribute;
import dev.jobradar.radar.interpretation.Interpretation.Derived;
import dev.jobradar.radar.interpretation.Interpretation.Provenance;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Derives a posting's attributes by the attribute rules (ADR-0018). Each source a rule reads — the provider's field,
 * the title, the locations, the description — gives a candidate with its provenance and confidence; the attribute's
 * precedence picks the effective one, and every candidate is kept, so a conflict is visible rather than resolved
 * silently. Contradictory words give unknown, and so does silence: unknown never excludes, it asks for a human look
 * (invariant 4). Words are matched on boundaries only (invariant 12).
 */
public class Interpreter {

    // "5+ years", "3-5 years", "5 to 7 years", "2 ani", "от 3 до 5 лет": the first number is the least asked for.
    private static final Pattern YEARS = Pattern.compile("(?<![\\p{L}\\p{N}])(\\d{1,2})\\s*\\+?\\s*"
            + "(?:(?:-|–|to|до)\\s*\\d{1,2}\\s*\\+?\\s*)?(?:years?|yrs|ani|лет|года|год)(?![\\p{L}\\p{N}])");
    private static final Pattern SENTENCES = Pattern.compile("[.;!?\\n]+");
    private static final Pattern WORDS = Pattern.compile("\\p{L}+");
    private static final Set<RoleStack> NOT_A_STACK = EnumSet.of(RoleStack.OTHER, RoleStack.UNKNOWN);

    private final AttributeRules rules;
    private final SkillMatcher skills;
    private final Map<String, Pattern> places = new LinkedHashMap<>();
    private final Map<String, String> placeCountry = new HashMap<>();
    private final Map<String, String> countryByName = new HashMap<>();
    private final Pattern countryNames;
    private final Map<String, Pattern> regions = new LinkedHashMap<>();
    private final Pattern scopeNames;
    private final Pattern scopeBefore;
    private final Pattern scopeAfter;
    private final Pattern notReach;
    private final Map<String, String> cuedCountryByName = new HashMap<>();
    private final Optional<Pattern> cuedCountryNames;
    private final Map<Seniority, Pattern> levels = new EnumMap<>(Seniority.class);
    private final List<Map.Entry<RoleFamily, Pattern>> families = new ArrayList<>();
    private final Pattern engineering;
    private final Pattern softwareTitles;
    private final Map<RoleStack, Pattern> stacks = new EnumMap<>(RoleStack.class);
    private final Map<WorkArrangement, Pattern> arrangementWords = new EnumMap<>(WorkArrangement.class);
    private final Map<WorkArrangement, Pattern> arrangementPhrases = new EnumMap<>(WorkArrangement.class);
    private final Optional<Pattern> notArrangements;
    private final Map<EmploymentType, Pattern> employmentPhrases = new EnumMap<>(EmploymentType.class);
    private final Map<String, String> languageByName = new HashMap<>();
    private final Pattern languageNames;
    private final Pattern requiredBefore;
    private final Pattern requiredAfter;
    private final Pattern optional;
    private final Pattern experience;
    private final Map<RoleStack, Set<String>> stackSkills = new EnumMap<>(RoleStack.class);
    private final Map<String, Set<String>> functionWords = new LinkedHashMap<>();
    private final Map<String, List<String>> languagesUsing = new HashMap<>();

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
        // "remote from LATAM", "based in the US", "EU only": a place in a description speaks of the posting's reach
        // only beside such words, never as "headquartered in the US".
        scopeBefore =
                Pattern.compile(Text.anyOf(rules.remoteScopeCues().before()).pattern() + "\\s+(?:the\\s+)?$");
        notReach = Text.anyOf(rules.remoteScopeCues().notReach());
        scopeAfter = Pattern.compile(
                "^\\s*[-–(]?\\s*" + Text.anyOf(rules.remoteScopeCues().after()).pattern());
        Set<String> placeNames = new LinkedHashSet<>(countryByName.keySet());
        rules.regions().forEach(region -> placeNames.addAll(region.names()));
        scopeNames = Text.anyOf(placeNames);
        rules.remoteScopeCues()
                .countries()
                .forEach(country -> country.names().forEach(name -> cuedCountryByName.put(name, country.code())));
        cuedCountryNames =
                cuedCountryByName.isEmpty() ? Optional.empty() : Optional.of(Text.exactly(cuedCountryByName.keySet()));
        rules.seniority().levels().forEach(level -> levels.put(level.level(), Text.anyOf(level.words())));
        rules.roleFamilies().forEach(family -> families.add(Map.entry(family.family(), Text.anyOf(family.words()))));
        engineering = Text.anyOf(rules.engineeringWords());
        softwareTitles = Text.anyOf(rules.softwareTitles());
        rules.roleStacks().forEach(stack -> stacks.put(stack.stack(), Text.anyOf(stack.words())));
        rules.workArrangements()
                .placeWords()
                .forEach(words -> arrangementWords.put(words.arrangement(), Text.anyOf(words.words())));
        rules.workArrangements()
                .descriptionPhrases()
                .forEach(words -> arrangementPhrases.put(words.arrangement(), Text.anyOf(words.words())));
        List<String> notArrangement = rules.workArrangements().notArrangements();
        notArrangements = notArrangement.isEmpty() ? Optional.empty() : Optional.of(Text.anyOf(notArrangement));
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
        experience = Text.anyOf(rules.seniority().experienceWords());
        for (AttributeRules.StackWords stack : rules.roleStacks()) {
            if (stack.skills() == null) {
                continue;
            }
            SkillDictionary.Category category = dictionary.categories().stream()
                    .filter(candidate -> candidate.key().equals(stack.skills()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Stack " + lower(stack.stack())
                            + " reads its skills from category " + stack.skills() + ", which the dictionary lacks"));
            stackSkills.put(stack.stack(), Set.copyOf(category.skills()));
        }
        rules.writtenIn()
                .languages()
                .forEach(language -> functionWords.put(language.code(), Set.copyOf(language.words())));
        Map<String, List<String>> using = new HashMap<>();
        functionWords.forEach((code, words) -> words.forEach(
                word -> using.computeIfAbsent(word, key -> new ArrayList<>()).add(code)));
        using.forEach((word, codes) -> languagesUsing.put(word, List.copyOf(codes)));
    }

    public Interpretation interpret(PostingText posting) {
        String title = Text.fold(posting.title());
        String description = Text.fold(posting.description());
        String locations = Text.fold(String.join(" | ", posting.locations()));
        String address = posting.url().map(Interpreter::pathWords).orElse("");
        List<SkillMatcher.Mention> mentions = skills.mentions(posting.title(), posting.description());
        List<Derived> derived = new ArrayList<>();
        List<String> cities = cities(title, locations, address, derived);
        countries(posting, locations, address, cities, derived);
        WorkArrangement arrangement = workArrangement(posting, title, locations, description, derived);
        if (arrangement == WorkArrangement.REMOTE) {
            remoteScope(posting, title, locations, description, derived);
        }
        seniority(posting, title, description, derived);
        Map<RoleStack, Integer> described = stackSkills(mentions);
        RoleFamily family = roleFamily(title, described, derived);
        roleStack(title, described, family, derived);
        employmentType(posting, title, description, derived);
        languages(title, description, derived);
        return new Interpretation(derived, mentions);
    }

    // The words of a page's path, "/job/Hlavn%C3%AD-m%C4%9Bsto-Praha-Software-Engineer/14" as "job hlavni mesto praha
    // software engineer 14": where a posting names no place, its address often does.
    private static String pathWords(String url) {
        String path = url.replaceFirst("^[a-zA-Z][a-zA-Z0-9+.-]*://[^/]*", "");
        String decoded;
        try {
            decoded = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            // A stray percent sign is not an escape: the path is read as written.
            decoded = path;
        }
        return Text.fold(decoded.replaceAll("[^\\p{L}\\p{N}]+", " "));
    }

    private List<String> cities(String title, String locations, String address, List<Derived> derived) {
        List<String> found = matchingPlaces(locations);
        Provenance provenance = Provenance.PROVIDER_FIELD;
        String where = "location";
        boolean high = true;
        if (found.isEmpty()) {
            found = matchingPlaces(title);
            provenance = Provenance.TEXT_INFERENCE;
            where = "title";
        }
        if (found.isEmpty()) {
            found = matchingPlaces(address);
            where = "address";
            high = false;
        }
        for (String city : found) {
            derived.add(new Derived(Attribute.CITY, city, provenance, high, Map.of("in", where), true));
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

    private void countries(
            PostingText posting, String locations, String address, List<String> cities, List<Derived> derived) {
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
        // Nor the title: the page's address, the weakest of the three.
        if (seen.isEmpty() && cities.isEmpty()) {
            for (Text.Found name : Text.all(countryNames, address)) {
                String code = countryByName.get(name.word());
                if (code != null && seen.add(code)) {
                    derived.add(new Derived(
                            Attribute.COUNTRY,
                            code,
                            Provenance.TEXT_INFERENCE,
                            false,
                            Map.of("in", "address", "found", name.word()),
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
        Map<AttributeRules.ArrangementSource, Derived> found = new EnumMap<>(AttributeRules.ArrangementSource.class);
        posting.field("workplace")
                .flatMap(this::arrangementOf)
                .ifPresent(value -> found.put(
                        AttributeRules.ArrangementSource.FIELD,
                        new Derived(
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
                .ifPresent(words -> found.put(
                        AttributeRules.ArrangementSource.TITLE,
                        new Derived(
                                Attribute.WORK_ARRANGEMENT,
                                lower(words.getKey()),
                                Provenance.TEXT_INFERENCE,
                                true,
                                Map.of("in", "title or location", "found", words.getValue()),
                                false)));
        // "Hybrid cloud" says nothing of where the work is done.
        String spoken = notArrangements
                .map(phrases -> phrases.matcher(description).replaceAll(" "))
                .orElse(description);
        single(arrangementPhrases, spoken)
                .ifPresent(phrase -> found.put(
                        AttributeRules.ArrangementSource.DESCRIPTION,
                        new Derived(
                                Attribute.WORK_ARRANGEMENT,
                                lower(phrase.getKey()),
                                Provenance.TEXT_INFERENCE,
                                false,
                                Map.of("in", "description", "found", phrase.getValue()),
                                false)));
        AttributeRules.ArrangementPrecedence precedence =
                rules.workArrangements().precedence();
        List<Derived> candidates = new ArrayList<>();
        boolean boardsDefault = posting.ofManyEmployers()
                && Optional.ofNullable(found.get(AttributeRules.ArrangementSource.FIELD))
                        .filter(field -> field.value().equals(lower(precedence.manyEmployersDefault())))
                        .isPresent();
        (boardsDefault ? precedence.manyEmployers() : precedence.employer())
                .forEach(source -> Optional.ofNullable(found.get(source)).ifPresent(candidates::add));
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

    private void remoteScope(
            PostingText posting, String title, String locations, String description, List<Derived> derived) {
        String field = posting.field("remote_scope").map(Text::fold).orElse("");
        String where = field.isEmpty() ? "title or location" : "provider field";
        Set<String> stated = scopeIn(field.isEmpty() ? title + " | " + locations : field);
        Provenance provenance = field.isEmpty() ? Provenance.TEXT_INFERENCE : Provenance.PROVIDER_FIELD;
        Set<String> described = new LinkedHashSet<>();
        List<String> phrases = new ArrayList<>();
        for (Text.Found name : Text.all(scopeNames, description)) {
            if (cued(description, name)) {
                described.addAll(scopeIn(name.word()));
                phrases.add(name.word());
            }
        }
        // Names that are ordinary words in lower case, such as "us", count only as written: "US only".
        String raw = posting.description();
        cuedCountryNames.ifPresent(pattern -> Text.all(pattern, raw).stream()
                .filter(name -> cued(raw, name))
                .forEach(name -> {
                    described.add(cuedCountryByName.get(name.word()));
                    phrases.add(name.word());
                }));
        boolean regionStated = stated.stream().anyMatch(regions::containsKey);
        Set<String> effective;
        if (described.isEmpty()) {
            effective = stated;
        } else if (stated.isEmpty() || stated.equals(Set.of("worldwide"))) {
            // A board that opens everything to everyone is narrowed by the posting's own words (ADR-0018 addendum of
            // 2026-10-08): "Worldwide" beside "remote from LATAM" is LATAM.
            effective = described;
        } else if (field.isEmpty() && !regionStated) {
            // A country among the locations is where the employer sits; the description says who may join from where.
            effective = new LinkedHashSet<>(stated);
            effective.addAll(described);
        } else {
            effective = new LinkedHashSet<>(stated);
            effective.retainAll(described);
        }
        Set<String> written = new HashSet<>();
        for (String value : stated) {
            once(
                    derived,
                    written,
                    new Derived(
                            Attribute.REMOTE_SCOPE,
                            value,
                            provenance,
                            true,
                            Map.of("in", where),
                            effective.contains(value)));
        }
        for (String value : described) {
            once(
                    derived,
                    written,
                    new Derived(
                            Attribute.REMOTE_SCOPE,
                            value,
                            Provenance.TEXT_INFERENCE,
                            false,
                            Map.of("in", "description", "found", String.join("; ", phrases)),
                            effective.contains(value)));
        }
        if (effective.isEmpty()) {
            derived.add(new Derived(
                    Attribute.REMOTE_SCOPE,
                    Interpretation.UNKNOWN,
                    Provenance.TEXT_INFERENCE,
                    false,
                    Map.of(
                            "reason",
                            stated.isEmpty()
                                    ? "remote, and nothing says from where"
                                    : "the board says " + stated + ", the description " + described),
                    true));
        }
    }

    // A region is kept by its name and by the countries it opens the posting to, so "EMEA" reads as open to Romania
    // without the reader knowing what EMEA covers.
    private Set<String> scopeIn(String text) {
        Set<String> scope = new LinkedHashSet<>();
        for (AttributeRules.Region region : rules.regions()) {
            if (regions.get(region.key()).matcher(text).find()) {
                scope.add(region.key());
                scope.addAll(region.countries());
            }
        }
        for (Text.Found name : Text.all(countryNames, text)) {
            Optional.ofNullable(countryByName.get(name.word())).ifPresent(scope::add);
        }
        return scope;
    }

    // Whether a place stands beside the words that make it the posting's reach; the text around it is folded here, so
    // a place found in the text as written is judged alike.
    private boolean cued(String text, Text.Found name) {
        String before = Text.fold(text.substring(Math.max(0, name.start() - 40), name.start()) + "#");
        String after = Text.fold("#" + text.substring(name.end(), Math.min(text.length(), name.end() + 20)));
        String preceding = before.substring(0, before.length() - 1);
        // "401k match (US only)" qualifies a benefit, not who may apply: a place opening a bracket is an aside.
        boolean aside = preceding.stripTrailing().endsWith("(");
        boolean beside = scopeBefore.matcher(preceding).find()
                || (!aside && scopeAfter.matcher(after.substring(1)).find());
        return beside
                && !notReach.matcher(Text.fold(sentenceAround(text, name))).find();
    }

    private static String sentenceAround(String text, Text.Found name) {
        Matcher ends = SENTENCES.matcher(text);
        int start = 0;
        int end = text.length();
        while (ends.find()) {
            if (ends.end() <= name.start()) {
                start = ends.end();
            } else if (ends.start() >= name.end()) {
                end = ends.start();
                break;
            }
        }
        return text.substring(start, end);
    }

    // One row per value and provenance, as radar.attribute keeps them; an effective one is not shadowed.
    private static void once(List<Derived> derived, Set<String> written, Derived candidate) {
        if (written.add(candidate.value() + "|" + candidate.provenance())) {
            derived.add(candidate);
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

    // The most years of experience a sentence about experience asks for, among the ones the rules give a level to.
    private Optional<Integer> yearsAsked(String description) {
        int most = -1;
        for (String sentence : SENTENCES.split(description)) {
            if (!experience.matcher(sentence).find()) {
                continue;
            }
            Matcher matcher = YEARS.matcher(sentence);
            while (matcher.find()) {
                int years = Integer.parseInt(matcher.group(1));
                if (rules.seniority().years().stream()
                        .anyMatch(range -> years >= range.from() && years <= range.to())) {
                    most = Math.max(most, years);
                }
            }
        }
        return most >= 0 ? Optional.of(most) : Optional.empty();
    }

    // How many different skills of each stack's category the posting asks for.
    private Map<RoleStack, Integer> stackSkills(List<SkillMatcher.Mention> mentions) {
        Map<RoleStack, Integer> counts = new EnumMap<>(RoleStack.class);
        stackSkills.forEach((stack, members) -> {
            int count = (int) mentions.stream()
                    .filter(mention -> members.contains(mention.skill()))
                    .count();
            if (count > 0) {
                counts.put(stack, count);
            }
        });
        return counts;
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
        Set<RoleStack> titled = stackMentions(title).keySet();
        boolean backend =
                titled.stream().anyMatch(stack -> !rules.frontendStacks().contains(stack));
        boolean frontend = titled.stream().anyMatch(rules.frontendStacks()::contains);
        // A language the title names says what the role builds in: it outranks the word of a family that only says
        // what the role is beside, a product or a trade (ADR-0018 addendum of 2026-11-16).
        boolean language = titled.stream()
                .anyMatch(stack -> !rules.frontendStacks().contains(stack) && !NOT_A_STACK.contains(stack));
        Derived outranked = null;
        for (Map.Entry<RoleFamily, Pattern> family : families) {
            Optional<String> word = Text.first(family.getValue(), title);
            if (word.isPresent()) {
                Derived named = new Derived(
                        Attribute.ROLE_FAMILY,
                        lower(family.getKey()),
                        Provenance.TEXT_INFERENCE,
                        true,
                        Map.of("in", "title", "found", word.get()),
                        false);
                if (language && rules.languageOutranks().contains(family.getKey())) {
                    outranked = named;
                } else {
                    candidates.add(named);
                }
                break;
            }
        }
        if (backend) {
            candidates.add(new Derived(
                    Attribute.ROLE_FAMILY,
                    lower(frontend ? RoleFamily.FULLSTACK : RoleFamily.BACKEND),
                    Provenance.TEXT_INFERENCE,
                    true,
                    Map.of("in", "title", "found", "stack " + titled),
                    false));
        }
        if (outranked != null) {
            // Kept beside the value it lost to, so the conflict stays visible (ADR-0018 §1).
            candidates.add(outranked);
        }
        // A software engineer whose title names no family builds the backend, unless the posting is built in a
        // frontend stack.
        Text.first(softwareTitles, title).ifPresent(words -> {
            Optional<RoleStack> frontendBuilt = plainly(described).filter(rules.frontendStacks()::contains);
            candidates.add(new Derived(
                    Attribute.ROLE_FAMILY,
                    lower(frontendBuilt.isPresent() ? RoleFamily.FRONTEND : RoleFamily.BACKEND),
                    Provenance.TEXT_INFERENCE,
                    frontendBuilt.isEmpty(),
                    frontendBuilt.isPresent()
                            ? Map.of(
                                    "in",
                                    "title and description",
                                    "found",
                                    words + ", mostly " + lower(frontendBuilt.get()))
                            : Map.of("in", "title", "found", words),
                    false));
        });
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

    // The stack a posting is built in: the one it clearly asks for, or the only one it names at all, since several
    // stacks have a single skill and could never reach the minimum.
    private Optional<RoleStack> dominant(Map<RoleStack, Integer> counts) {
        Set<RoleStack> named = counts.keySet().stream()
                .filter(stack -> !NOT_A_STACK.contains(stack))
                .collect(Collectors.toSet());
        return plainly(counts)
                .or(() -> named.size() == 1 ? Optional.of(named.iterator().next()) : Optional.empty());
    }

    // The one stack a posting is clearly built in: enough of its skills, and far more than of any other. A backend
    // stack asked for enough leaves the frontend skills beside it out of the comparison.
    private Optional<RoleStack> plainly(Map<RoleStack, Integer> counts) {
        int minimum = rules.descriptionStack().minimumSkills();
        boolean backend = counts.entrySet().stream()
                .anyMatch(entry -> !NOT_A_STACK.contains(entry.getKey())
                        && !rules.frontendStacks().contains(entry.getKey())
                        && entry.getValue() >= minimum);
        List<Map.Entry<RoleStack, Integer>> ranked = counts.entrySet().stream()
                .filter(entry -> !NOT_A_STACK.contains(entry.getKey()))
                .filter(entry -> !backend || !rules.frontendStacks().contains(entry.getKey()))
                .sorted(Map.Entry.<RoleStack, Integer>comparingByValue().reversed())
                .toList();
        if (ranked.isEmpty() || ranked.getFirst().getValue() < minimum) {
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
        writtenIn(description).ifPresent(written -> {
            required.add(written.code());
            derived.add(new Derived(
                    Attribute.LANGUAGE_REQUIREMENT,
                    written.code(),
                    Provenance.TEXT_INFERENCE,
                    true,
                    Map.of("in", "description", "reason", "written in " + written.code(), "found", written.shares()),
                    true));
        });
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

    private record Written(String code, String shares) {}

    // The language whose function words make the largest share of the text, when it leads clearly and the text is
    // not in two languages, English or Russian one of them; a text too short to tell is in no language. A word
    // several languages use counts for each, split between them.
    private Optional<Written> writtenIn(String description) {
        AttributeRules.WrittenIn written = rules.writtenIn();
        List<String> words = new ArrayList<>();
        Matcher matcher = WORDS.matcher(description);
        while (matcher.find()) {
            words.add(matcher.group());
        }
        if (words.size() < written.minimumWords()) {
            return Optional.empty();
        }
        Map<String, Double> counted = new LinkedHashMap<>();
        Map<String, Integer> own = new HashMap<>();
        functionWords.keySet().forEach(code -> counted.put(code, 0.0));
        for (String word : words) {
            List<String> codes = languagesUsing.getOrDefault(word, List.of());
            codes.forEach(code -> counted.merge(code, 1.0 / codes.size(), Double::sum));
            if (codes.size() == 1) {
                own.merge(codes.getFirst(), 1, Integer::sum);
            }
        }
        Map<String, Integer> percent = new LinkedHashMap<>();
        counted.forEach((code, count) -> percent.put(code, (int) (100 * count / words.size())));
        List<Map.Entry<String, Integer>> ranked = percent.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .toList();
        Map.Entry<String, Integer> top = ranked.getFirst();
        int second = ranked.size() > 1 ? ranked.get(1).getValue() : 0;
        boolean clear = top.getValue() >= written.share() && top.getValue() * 100 >= written.lead() * second;
        // English or Russian beside another language, either way round, is a text in both, and so in neither alone: a
        // bilingual posting is not set apart for its other language (the owner's decision of 2026-10-08). Their share
        // is counted by the words only they use, so a Bulgarian text is not partly Russian for "и" and "на".
        boolean alone = written.partlyIn().contains(top.getKey())
                ? second < written.partly()
                : written.partlyIn().stream()
                        .allMatch(code -> 100 * own.getOrDefault(code, 0) / words.size() < written.partly());
        if (!clear || !alone) {
            return Optional.empty();
        }
        String shares = ranked.stream()
                        .limit(2)
                        .map(entry -> entry.getKey() + " " + entry.getValue() + "%")
                        .collect(Collectors.joining(", "))
                + " of " + words.size() + " words";
        return Optional.of(new Written(top.getKey(), shares));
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
