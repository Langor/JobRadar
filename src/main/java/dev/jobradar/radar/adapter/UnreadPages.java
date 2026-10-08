package dev.jobradar.radar.adapter;

import java.net.URI;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The posting pages an attempt read that described no posting, and why. One such page leaves one posting
 * undescribed and the board stands; a share of them that nobody sees can hide a template change for weeks, so the
 * board's outcome carries them (invariant 11).
 *
 * @param read how many posting pages the attempt read
 * @param pages the ones of them that described no posting
 */
public record UnreadPages(int read, List<UnreadPage> pages) {

    public static final UnreadPages NONE = new UnreadPages(0, List.of());

    public UnreadPages {
        pages = List.copyOf(pages);
        if (pages.size() > read) {
            throw new IllegalArgumentException(pages.size() + " unread pages of " + read + " read");
        }
    }

    /**
     * One page that described no posting.
     *
     * @param reason why, without the page's own address, so that pages failing alike share one reason
     */
    public record UnreadPage(URI address, String reason) {

        public UnreadPage {
            Objects.requireNonNull(address, "address");
            Objects.requireNonNull(reason, "reason");
        }
    }

    public boolean any() {
        return !pages.isEmpty();
    }

    /** Each reason with how many pages gave it, the most common first. */
    public Map<String, Long> reasons() {
        Map<String, Long> counted = pages.stream()
                .collect(Collectors.groupingBy(UnreadPage::reason, LinkedHashMap::new, Collectors.counting()));
        return counted.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()))
                .collect(Collectors.toMap(
                        Map.Entry::getKey, Map.Entry::getValue, (first, second) -> first, LinkedHashMap::new));
    }

    /** "45 of 385 posting pages described no posting: a JobPosting without a title on the page (45)". */
    public String summary(int reasonsShown) {
        Map<String, Long> reasons = reasons();
        String shown = reasons.entrySet().stream()
                .limit(reasonsShown)
                .map(reason -> reason.getKey() + " (" + reason.getValue() + ")")
                .collect(Collectors.joining("; "));
        int more = reasons.size() - reasonsShown;
        return pages.size() + " of " + read + " posting pages described no posting: " + shown
                + (more > 0 ? "; " + more + " other reason(s)" : "");
    }

    /** The reason without the page's addresses, which every message of one kind names and each differently. */
    public static String withoutAddress(String reason, URI... addresses) {
        String text = reason;
        // The longest first: a requested address can be the start of the one that answered.
        for (String address : Arrays.stream(addresses)
                .map(URI::toString)
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList()) {
            text = text.replace(address, "the page");
        }
        return text.strip();
    }
}
