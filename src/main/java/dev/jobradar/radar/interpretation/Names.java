package dev.jobradar.radar.interpretation;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The formats rule sets and the configuration use for the words they share: keys in lower kebab case, countries
 * as ISO 3166 alpha-2 codes, languages as ISO 639-1 codes. Checked where a file is read, so a misspelling stops
 * the application with the name of what was wrong instead of matching nothing later.
 */
public final class Names {

    private static final Pattern KEY = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern COUNTRY = Pattern.compile("[A-Z]{2}");
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2}");

    private Names() {}

    public static String requireKey(String what, String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException(what + " must be lower-kebab-case, was '" + key + "'");
        }
        return key;
    }

    public static String requireCountry(String country) {
        if (country == null || !COUNTRY.matcher(country).matches()) {
            throw new IllegalArgumentException(
                    "A country is an ISO 3166 alpha-2 code such as RO, was '" + country + "'");
        }
        return country;
    }

    public static String requireLanguage(String language) {
        if (language == null || !LANGUAGE.matcher(language).matches()) {
            throw new IllegalArgumentException("A language is an ISO 639-1 code such as en, was '" + language + "'");
        }
        return language;
    }

    /**
     * A list whose order means nothing, in the one order its canonical form uses: each element checked, duplicates
     * dropped, sorted. Empty when absent.
     */
    public static <T> List<T> asSet(Collection<T> items, Function<T, T> check, Comparator<? super T> order) {
        if (items == null) {
            return List.of();
        }
        return items.stream()
                .map(item -> check.apply(Objects.requireNonNull(item, "entry")))
                .distinct()
                .sorted(order)
                .toList();
    }

    /** Like {@link #asSet}, but a value the rules mean to leave open stays absent rather than becoming empty. */
    public static <T> List<T> asSetOrNull(Collection<T> items, Function<T, T> check, Comparator<? super T> order) {
        return items == null ? null : asSet(items, check, order);
    }
}
