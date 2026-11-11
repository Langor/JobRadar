package dev.jobradar.radar.scan;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * What the application does after it has imported its configuration.
 *
 * @param mode {@code off} to wait for nothing but requests; {@code run} to poll the boards once, write the report,
 *     queue and deliver the digest, and exit; {@code rebuild} to re-read the latest attempts from the archive,
 *     recompute and write the report without touching the network or delivering anything, and exit; {@code deliver}
 *     to send what is waiting in the queue, and exit; {@code reindex} to write the search index from what the
 *     database holds, and exit
 * @param lockAtMostFor how long a run's lock outlives a process that died holding it
 */
@ConfigurationProperties("jobradar.scan")
public record ScanProperties(
        @DefaultValue("off") Mode mode,
        @DefaultValue("PT3H") Duration lockAtMostFor) {

    public ScanProperties {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(lockAtMostFor, "lockAtMostFor");
    }

    public enum Mode {
        OFF,
        RUN,
        REBUILD,
        DELIVER,
        REINDEX
    }
}
