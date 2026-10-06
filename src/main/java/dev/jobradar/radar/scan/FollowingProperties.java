package dev.jobradar.radar.scan;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How far a run follows the links of copies to their own pages (ADR-0026).
 *
 * @param pagesPerRun at most so many pages a run, so a first pass over a backlog spreads over several runs
 * @param pagesPerHost at most so many pages of one host a run, so one slow host does not hold the run
 * @param checkEvery how long a copy's page is left alone after a check
 * @param delay the least time between two requests to a host no board declares; its robots.txt can only lengthen it
 * @param disabledHosts hosts never followed, by name, such as {@code jobs.example.org}
 */
@ConfigurationProperties("jobradar.following")
public record FollowingProperties(
        @DefaultValue("400") int pagesPerRun,
        @DefaultValue("80") int pagesPerHost,
        @DefaultValue("P3D") Duration checkEvery,
        @DefaultValue("1s") Duration delay,
        @DefaultValue List<String> disabledHosts) {

    public FollowingProperties {
        if (pagesPerRun < 0 || pagesPerHost < 0) {
            throw new IllegalArgumentException("The caps on followed pages are zero or more");
        }
        if (checkEvery.isNegative() || delay.isNegative()) {
            throw new IllegalArgumentException("The check interval and the delay are zero or more");
        }
        disabledHosts = List.copyOf(disabledHosts.stream()
                .map(host -> host.strip().toLowerCase(Locale.ROOT))
                .toList());
    }
}
