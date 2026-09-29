package dev.jobradar.harvest.source;

import java.time.Duration;
import java.util.Objects;

/**
 * How politely one host is treated: the least time between the starts of two requests to it, and how many
 * requests to it may run at once.
 */
public record HostPolicy(Duration delay, int maxConcurrency) {

    public HostPolicy {
        Objects.requireNonNull(delay, "delay");
        if (delay.isNegative()) {
            throw new IllegalArgumentException("A delay cannot be negative, was " + delay);
        }
        if (maxConcurrency < 1) {
            throw new IllegalArgumentException("At least one request must be allowed, was " + maxConcurrency);
        }
    }

    /** A host that answers several sources is treated as the strictest of them asks. */
    public HostPolicy stricterOf(HostPolicy other) {
        return new HostPolicy(
                delay.compareTo(other.delay) >= 0 ? delay : other.delay,
                Math.min(maxConcurrency, other.maxConcurrency));
    }

    public HostPolicy withDelayOfAtLeast(Duration floor) {
        return delay.compareTo(floor) >= 0 ? this : new HostPolicy(floor, maxConcurrency);
    }
}
