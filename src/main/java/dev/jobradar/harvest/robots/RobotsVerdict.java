package dev.jobradar.harvest.robots;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Whether one address may be fetched, and the delay the host asked for, if it asked.
 *
 * <p>{@code unreadable} marks a refusal that comes from a robots.txt nobody could read rather than from its rules.
 * RFC 9309 disallows everything then, but it is a failure to learn the host's policy, not the policy: a source
 * refused that way is not blocked by its host, and the next read may well allow it.
 */
public record RobotsVerdict(boolean allowed, Optional<Duration> crawlDelay, boolean unreadable) {

    public RobotsVerdict {
        Objects.requireNonNull(crawlDelay, "crawlDelay");
        if (allowed && unreadable) {
            throw new IllegalArgumentException("A robots.txt that could not be read allows nothing");
        }
    }

    /** What the host's own answer decides: its file's rules, or everything when it has no file. */
    public static RobotsVerdict of(boolean allowed, Optional<Duration> crawlDelay) {
        return new RobotsVerdict(allowed, crawlDelay, false);
    }

    /** Nothing may be asked, because robots.txt could not be read and no earlier answer of the host is known. */
    public static RobotsVerdict fileUnreadable() {
        return new RobotsVerdict(false, Optional.empty(), true);
    }
}
