package dev.jobradar.radar.interpretation;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Matching words in postings the one way this system allows: on word boundaries, never inside another word, so
 * {@code java} is not found in {@code JavaScript} and {@code scala} not in {@code Scalable} (invariant 12). Text and
 * words are folded alike — lower case, diacritics dropped — so {@code București} and {@code Bucuresti} are one city.
 */
public final class Text {

    // A boundary is anything that is not a letter or a digit: "java/kotlin", "java-based" and "(java)" all match.
    private static final String BEFORE = "(?<![\\p{L}\\p{N}])";
    private static final String AFTER = "(?![\\p{L}\\p{N}])";

    private Text() {}

    /** Lower case, without diacritics, with every run of whitespace a single space. */
    public static String fold(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .strip();
    }

    /**
     * A pattern finding any of the words, folded, in folded text. Longer words are tried first, so "spring boot" is
     * found as itself and not as "spring"; a space in a word matches a space or a hyphen.
     */
    public static Pattern anyOf(Collection<String> words) {
        return compile(words, false);
    }

    /** Like {@link #anyOf}, but matched against the text as written: for words that are capitalised on purpose. */
    public static Pattern exactly(Collection<String> words) {
        return compile(words, true);
    }

    /** The first word the pattern finds, or none. */
    public static Optional<String> first(Pattern words, String text) {
        Matcher matcher = words.matcher(text);
        return matcher.find() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /** Every occurrence, in order, with where it was found. */
    public static List<Found> all(Pattern words, String text) {
        List<Found> found = new ArrayList<>();
        Matcher matcher = words.matcher(text);
        while (matcher.find()) {
            found.add(new Found(matcher.group(1), matcher.start(1), matcher.end(1)));
        }
        return found;
    }

    /** One occurrence of a word in a text. */
    public record Found(String word, int start, int end) {}

    private static Pattern compile(Collection<String> words, boolean exact) {
        if (words.isEmpty()) {
            throw new IllegalArgumentException("A pattern needs at least one word");
        }
        String alternatives = words.stream()
                .map(word -> exact ? word.strip() : fold(word))
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
                .map(word -> Pattern.quote(word).replace(" ", "\\E[\\s-]+\\Q"))
                .collect(Collectors.joining("|"));
        return Pattern.compile(BEFORE + "(" + alternatives + ")" + AFTER);
    }
}
