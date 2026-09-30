package dev.jobradar.radar.market;

import dev.jobradar.radar.interpretation.Names;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.RoleStack;
import dev.jobradar.radar.interpretation.Seniority;
import java.util.Comparator;
import java.util.List;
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
