package dev.jobradar.harvest.hostlimit;

import dev.jobradar.harvest.source.HostPolicy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The policy for a host no source declares — the target of a redirect, or pages served from another host —
 * and how many failures in a row make a host given up on for the rest of a run (ADR-0019).
 */
@ConfigurationProperties("jobradar.harvest.hosts")
public record HostLimitProperties(
        @DefaultValue("2s") Duration defaultDelay,
        @DefaultValue("1") int defaultMaxConcurrency,
        @DefaultValue("3") int failureThreshold) {

    public HostLimitProperties {
        if (failureThreshold < 1) {
            throw new IllegalArgumentException("The failure threshold is at least one, was " + failureThreshold);
        }
        // Checked here rather than on first use, so a bad setting stops the application at startup.
        if (defaultDelay.isNegative() || defaultMaxConcurrency < 1) {
            throw new IllegalArgumentException("The default host policy needs a delay of zero or more and at least"
                    + " one request at a time, was " + defaultDelay + " and " + defaultMaxConcurrency);
        }
    }

    public HostPolicy defaultPolicy() {
        return new HostPolicy(defaultDelay, defaultMaxConcurrency);
    }
}
