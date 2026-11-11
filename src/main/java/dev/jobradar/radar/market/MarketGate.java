package dev.jobradar.radar.market;

import dev.jobradar.radar.interpretation.Names;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RoleStack;
import dev.jobradar.radar.interpretation.Seniority;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Which vacancies a market slice counts: the denominator of every frequency, kept apart from any person's
 * scoring profile and versioned like the other rule sets, because comparability depends on it (ADR-0017).
 *
 * <p>A gate names the values it wants and never {@code unknown}: a vacancy whose attribute is unknown passes and
 * is flagged for a human look, because unknown never excludes (invariant 4). That is rule code, not configuration.
 *
 * @param countries where a vacancy counts when it is located there
 * @param remoteOpenTo where applicants of a remote vacancy must be allowed to live for it to count; empty when a
 *     remote vacancy counts only by its own location
 * @param postingLanguages the languages a posting may be written in
 */
public record MarketGate(
        String name,
        List<String> countries,
        List<String> remoteOpenTo,
        List<RoleFamily> roleFamilies,
        List<RoleStack> roleStacks,
        List<Seniority> seniorities,
        List<String> postingLanguages) {

    private static final String UNKNOWN = "unknown";

    public MarketGate {
        Names.requireKey("A market gate name", name);
        countries = List.copyOf(
                required("countries", Names.asSet(countries, Names::requireCountry, Comparator.naturalOrder())));
        remoteOpenTo = List.copyOf(Names.asSet(remoteOpenTo, Names::requireCountry, Comparator.naturalOrder()));
        roleFamilies = List.copyOf(
                required("role-families", Names.asSet(roleFamilies, known("role family"), Comparator.naturalOrder())));
        roleStacks = List.copyOf(
                required("role-stacks", Names.asSet(roleStacks, known("role stack"), Comparator.naturalOrder())));
        seniorities = List.copyOf(
                required("seniorities", Names.asSet(seniorities, known("seniority"), Comparator.naturalOrder())));
        postingLanguages = List.copyOf(required(
                "posting-languages", Names.asSet(postingLanguages, Names::requireLanguage, Comparator.naturalOrder())));
    }

    /**
     * Whether a slice counts this vacancy. A value the gate does not name fails it; a value nobody could derive
     * never does (invariant 4), and is named in the judgement instead, so a slice can say how many of its vacancies
     * it counted on an attribute it does not know.
     */
    public Judgement judge(Described vacancy) {
        List<String> unknown = new ArrayList<>();
        boolean fails =
                switch (place(vacancy)) {
                    case INSIDE -> false;
                    case UNKNOWN -> {
                        unknown.add("place");
                        yield false;
                    }
                    case OUTSIDE -> true;
                };
        fails |= outside("role family", vacancy.roleFamily(), named(roleFamilies), unknown);
        fails |= outside("role stack", vacancy.roleStack(), named(roleStacks), unknown);
        fails |= outside("seniority", vacancy.seniority(), named(seniorities), unknown);
        List<String> written = vacancy.languages().stream()
                .filter(language -> !language.equals(UNKNOWN))
                .toList();
        if (written.isEmpty()) {
            unknown.add("language");
        } else if (!postingLanguages.containsAll(written)) {
            // A posting written in, or asking for, a language the gate does not count is another market's.
            fails = true;
        }
        return fails ? Judgement.FAILS : new Judgement(true, unknown);
    }

    // Located in a country of the gate, or remote and open to one. A remote posting that does not say who may apply,
    // and a posting abroad that does not say whether it is remote, could each be either.
    private Place place(Described vacancy) {
        if (vacancy.countries().stream().anyMatch(countries::contains)) {
            return Place.INSIDE;
        }
        if (remoteOpenTo.isEmpty()) {
            return vacancy.countries().isEmpty() ? Place.UNKNOWN : Place.OUTSIDE;
        }
        if (vacancy.workArrangement().equals("remote")) {
            List<String> scope = vacancy.remoteScope();
            if (scope.isEmpty() || scope.contains(UNKNOWN)) {
                return Place.UNKNOWN;
            }
            return scope.contains("worldwide") || scope.stream().anyMatch(remoteOpenTo::contains)
                    ? Place.INSIDE
                    : Place.OUTSIDE;
        }
        return vacancy.countries().isEmpty() || vacancy.workArrangement().equals(UNKNOWN)
                ? Place.UNKNOWN
                : Place.OUTSIDE;
    }

    private static boolean outside(String attribute, String value, List<String> named, List<String> unknown) {
        if (value.equals(UNKNOWN)) {
            unknown.add(attribute);
            return false;
        }
        return !named.contains(value);
    }

    private static List<String> named(List<? extends Enum<?>> values) {
        return values.stream()
                .map(value -> value.name().toLowerCase(Locale.ROOT))
                .toList();
    }

    private enum Place {
        INSIDE,
        UNKNOWN,
        OUTSIDE
    }

    /**
     * What the gate reads of a vacancy: its effective attributes, as the vocabularies of the schema spell them.
     *
     * @param countries where it is located; empty when nothing says
     * @param remoteScope who may take it remotely: country codes, {@code worldwide} or {@code unknown}
     * @param languages the languages it is written in or asks for; empty when none could be told
     */
    public record Described(
            List<String> countries,
            String workArrangement,
            List<String> remoteScope,
            String roleFamily,
            String roleStack,
            String seniority,
            List<String> languages) {

        public Described {
            countries = List.copyOf(countries);
            remoteScope = List.copyOf(remoteScope);
            languages = List.copyOf(languages);
        }
    }

    /**
     * The gate's answer for one vacancy.
     *
     * @param unknown the attributes it passed on without their being known; empty when it passes on what it states
     */
    public record Judgement(boolean passes, List<String> unknown) {

        static final Judgement FAILS = new Judgement(false, List.of());

        public Judgement {
            unknown = List.copyOf(unknown);
        }

        /** Passes on what the vacancy states, with nothing taken on trust: what a slice counts (ADR-0017 addendum). */
        public boolean certain() {
            return passes && unknown.isEmpty();
        }
    }

    private static <T> List<T> required(String field, List<T> values) {
        if (values.isEmpty()) {
            throw new IllegalArgumentException("A market gate needs at least one of " + field);
        }
        return values;
    }

    private static <T extends Enum<T>> Function<T, T> known(String what) {
        return value -> {
            if (value.name().equals("UNKNOWN")) {
                throw new IllegalArgumentException(
                        "A market gate never names an unknown " + what + "; unknown passes by rule (invariant 4)");
            }
            return value;
        };
    }
}
