package dev.jobradar.radar.adapter;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.Optional;

/**
 * Countries as providers name them — {@code RO}, {@code ROU}, {@code Romania}, {@code România} — read as ISO 3166
 * alpha-2 codes. Anything else is no country at all rather than a guess.
 */
public final class Countries {

    private static final Map<String, String> BY_NAME = names();

    private Countries() {}

    public static Optional<String> iso2(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_NAME.get(fold(name)));
    }

    /**
     * The one country a posting's locations name, each read as a whole or by its last comma-separated part, as in
     * {@code Bucharest, Romania}; empty when they name none or several.
     */
    public static Optional<String> single(List<String> locations) {
        List<String> found = locations.stream()
                .map(location -> iso2(location).or(() -> lastPart(location)))
                .flatMap(Optional::stream)
                .distinct()
                .toList();
        return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty();
    }

    // "San Francisco, CA" is California, not Canada: after a comma, two letters are too often a state or a region.
    private static Optional<String> lastPart(String location) {
        String last = location.substring(location.lastIndexOf(',') + 1).strip();
        return last.length() <= 2 ? Optional.empty() : iso2(last);
    }

    private static Map<String, String> names() {
        Map<String, String> names = new HashMap<>();
        for (String code : Locale.getISOCountries()) {
            Locale country = Locale.of("", code);
            names.put(fold(code), code);
            names.put(fold(country.getDisplayCountry(Locale.ENGLISH)), code);
            threeLetters(country).ifPresent(iso3 -> names.put(fold(iso3), code));
        }
        names.put(fold("România"), "RO");
        names.put(fold("Romania (RO)"), "RO");
        names.put(fold("United States of America"), "US");
        names.put(fold("USA"), "US");
        names.put(fold("UK"), "GB");
        names.put(fold("Great Britain"), "GB");
        names.put(fold("Czech Republic"), "CZ");
        return Map.copyOf(names);
    }

    // A code with no three-letter form is still known by its two letters and its name.
    private static Optional<String> threeLetters(Locale country) {
        try {
            return Optional.of(country.getISO3Country());
        } catch (MissingResourceException e) {
            return Optional.empty();
        }
    }

    static String fold(String text) {
        return Normalizer.normalize(text.strip(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
    }
}
