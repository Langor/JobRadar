package dev.jobradar.harvest.fetch;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Transport settings that are not provider knowledge. Timeouts of ordinary requests travel with each request
 * (ADR-0022 addendum); only robots.txt, which no adapter asks for, has its timeouts here.
 */
@ConfigurationProperties("jobradar.harvest.fetch")
public record FetchProperties(
        @DefaultValue("16MB") DataSize maxBodySize,
        @DefaultValue("5") int maxRedirects,
        @DefaultValue Retry retry,
        @DefaultValue RobotsTimeouts robotsTimeouts) {

    // A body is held in memory whole, so the cap must fit an array with room to spare.
    private static final DataSize LARGEST_CAP = DataSize.ofMegabytes(512);

    public FetchProperties {
        Objects.requireNonNull(maxBodySize, "maxBodySize");
        Objects.requireNonNull(retry, "retry");
        Objects.requireNonNull(robotsTimeouts, "robotsTimeouts");
        if (maxBodySize.toBytes() < 1 || maxBodySize.compareTo(LARGEST_CAP) > 0) {
            throw new IllegalArgumentException(
                    "The body cap is between 1 byte and " + LARGEST_CAP + ", was " + maxBodySize);
        }
        if (maxRedirects < 0) {
            throw new IllegalArgumentException("Redirects to follow cannot be negative, was " + maxRedirects);
        }
    }

    /**
     * Retries with exponential backoff and jitter, from the platform (ADR-0019). {@code longestRetryAfter} is
     * the longest pause a host may ask for and still be retried within the same fetch. {@code rateLimitedPause} is
     * the pause a 429 that names none asks for: without it the request would be repeated after seconds, barely
     * slower than the traffic that was refused (ADR-0013 addendum of 2026-10-22).
     */
    public record Retry(
            @DefaultValue("2") int maxRetries,
            @DefaultValue("2s") Duration delay,
            @DefaultValue("2.0") double multiplier,
            @DefaultValue("30s") Duration maxDelay,
            @DefaultValue("500ms") Duration jitter,
            @DefaultValue("60s") Duration longestRetryAfter,
            @DefaultValue("30s") Duration rateLimitedPause) {

        public Retry {
            Objects.requireNonNull(delay, "delay");
            Objects.requireNonNull(maxDelay, "maxDelay");
            Objects.requireNonNull(jitter, "jitter");
            Objects.requireNonNull(longestRetryAfter, "longestRetryAfter");
            Objects.requireNonNull(rateLimitedPause, "rateLimitedPause");
            if (maxRetries < 0
                    || multiplier < 1
                    || delay.isNegative()
                    || jitter.isNegative()
                    || maxDelay.compareTo(delay) < 0
                    || longestRetryAfter.isNegative()
                    || rateLimitedPause.isNegative()) {
                throw new IllegalArgumentException("Inconsistent retry settings: " + this);
            }
        }
    }

    public record RobotsTimeouts(
            @DefaultValue("5s") Duration connect,
            @DefaultValue("10s") Duration response,
            @DefaultValue("20s") Duration total) {

        public FetchTimeouts toTimeouts() {
            return new FetchTimeouts(connect, response, total);
        }
    }
}
