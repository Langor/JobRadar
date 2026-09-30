package dev.jobradar.radar.company;

import dev.jobradar.radar.interpretation.Names;
import dev.jobradar.radar.interpretation.RoleFamily;
import dev.jobradar.radar.interpretation.WorkArrangement;
import java.util.Comparator;
import java.util.List;

/**
 * What a board claims to cover (ADR-0014). An absent restriction covers everything on its axis; an empty one is
 * refused, because a board that covers nothing would silently stop being evidence of absence. Scope decides which
 * intents poll a board and whether its absence counts for them, so it is declared for every board.
 *
 * @param countries ISO 3166 alpha-2 codes
 * @param languages ISO 639-1 codes of the postings
 */
public record Scope(
        List<String> countries,
        List<WorkArrangement> workArrangements,
        List<RoleFamily> roleFamilies,
        List<String> languages) {

    /** A board that claims to cover every vacancy of its employer. */
    public static final Scope EVERYTHING = new Scope(null, null, null, null);

    public Scope {
        List<String> checkedCountries = restriction(
                "countries", Names.asSetOrNull(countries, Names::requireCountry, Comparator.naturalOrder()));
        List<WorkArrangement> checkedArrangements = restriction(
                "work-arrangements", Names.asSetOrNull(workArrangements, Scope::named, Comparator.naturalOrder()));
        List<RoleFamily> checkedFamilies =
                restriction("role-families", Names.asSetOrNull(roleFamilies, Scope::named, Comparator.naturalOrder()));
        List<String> checkedLanguages = restriction(
                "languages", Names.asSetOrNull(languages, Names::requireLanguage, Comparator.naturalOrder()));
        countries = checkedCountries == null ? null : List.copyOf(checkedCountries);
        workArrangements = checkedArrangements == null ? null : List.copyOf(checkedArrangements);
        roleFamilies = checkedFamilies == null ? null : List.copyOf(checkedFamilies);
        languages = checkedLanguages == null ? null : List.copyOf(checkedLanguages);
    }

    private static <T> List<T> restriction(String axis, List<T> values) {
        if (values != null && values.isEmpty()) {
            throw new IllegalArgumentException(
                    "A scope restriction on " + axis + " cannot be empty: leave it out to cover everything");
        }
        return values;
    }

    private static <T extends Enum<?>> T named(T value) {
        if (value.name().equals("UNKNOWN")) {
            throw new IllegalArgumentException("A scope names what a board covers; unknown is not a thing to cover");
        }
        return value;
    }
}
