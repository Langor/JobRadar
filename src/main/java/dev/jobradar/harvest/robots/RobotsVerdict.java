package dev.jobradar.harvest.robots;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/** Whether one address may be fetched, and the delay the host asked for, if it asked. */
public record RobotsVerdict(boolean allowed, Optional<Duration> crawlDelay) {

    public RobotsVerdict {
        Objects.requireNonNull(crawlDelay, "crawlDelay");
    }
}
