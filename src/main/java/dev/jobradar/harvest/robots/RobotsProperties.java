package dev.jobradar.harvest.robots;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * How long a robots.txt is trusted, and how much of one is read. RFC 9309 asks for no more than 24 hours of
 * caching and at least 500 KiB of parsing. A host that could not be reached is asked again sooner.
 */
@ConfigurationProperties("jobradar.harvest.robots")
public record RobotsProperties(
        @DefaultValue("24h") Duration timeToLive,
        @DefaultValue("1h") Duration unreachableTimeToLive,
        @DefaultValue("500KB") DataSize maxSize) {

    public RobotsProperties {
        Objects.requireNonNull(timeToLive, "timeToLive");
        Objects.requireNonNull(unreachableTimeToLive, "unreachableTimeToLive");
        Objects.requireNonNull(maxSize, "maxSize");
        if (!timeToLive.isPositive() || !unreachableTimeToLive.isPositive() || maxSize.toBytes() < 1) {
            throw new IllegalArgumentException("robots.txt lifetimes and size must be positive");
        }
    }
}
