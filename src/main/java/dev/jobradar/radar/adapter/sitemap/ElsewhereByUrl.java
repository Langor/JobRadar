package dev.jobradar.radar.adapter.sitemap;

import dev.jobradar.radar.posting.Postings;
import java.net.URI;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The URL pre-filter of ADR-0021 §3, learned from the board's own pages instead of a list of the world's cities. Some
 * sites put the place in a posting's address — {@code /en/job/makati-city/...} — and the pages read so far say, in
 * their markup, which country each place is in. A page whose place was only ever seen outside the board's scope is
 * not fetched. It only ever excludes (invariant 5): a place seen fewer than twice, or ever inside the scope, and an
 * address with no place in it, are fetched as always.
 */
final class ElsewhereByUrl implements Predicate<URI> {

    // The segment after "job" when another segment follows it: /job/{place}/{title}/..., or /job/{City}-{Title}/{id}.
    private static final Pattern PLACE = Pattern.compile("(?i)/jobs?/([^/]+)/[^/]");
    private static final int EVIDENCE = 2;

    private final Set<String> elsewhere;

    private ElsewhereByUrl(Set<String> elsewhere) {
        this.elsewhere = Set.copyOf(elsewhere);
    }

    /** What the board's known postings teach about its places; nothing when its scope names no country. */
    static ElsewhereByUrl learn(Collection<Postings.Known> known, List<String> scope) {
        if (scope.isEmpty()) {
            return new ElsewhereByUrl(Set.of());
        }
        Map<String, Integer> outside = new HashMap<>();
        Set<String> inside = new HashSet<>();
        for (Postings.Known posting : known) {
            Optional<String> place = place("https://" + posting.externalId());
            if (place.isEmpty() || posting.country().isEmpty()) {
                continue;
            }
            if (scope.contains(posting.country().get())) {
                inside.add(place.get());
            } else {
                outside.merge(place.get(), 1, Integer::sum);
            }
        }
        Set<String> elsewhere = new HashSet<>();
        outside.forEach((place, count) -> {
            if (count >= EVIDENCE && !inside.contains(place)) {
                elsewhere.add(place);
            }
        });
        return new ElsewhereByUrl(elsewhere);
    }

    @Override
    public boolean test(URI location) {
        return place(location.toString()).filter(elsewhere::contains).isPresent();
    }

    // The first word of the place segment, lower case: "makati" of makati-city, "cluj" of Cluj-Java-Developer.
    private static Optional<String> place(String address) {
        Matcher matcher = PLACE.matcher(address);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String segment = matcher.group(1).toLowerCase(Locale.ROOT);
        String word = segment.split("[-_%]", 2)[0];
        return word.isBlank() || word.chars().allMatch(Character::isDigit) ? Optional.empty() : Optional.of(word);
    }
}
