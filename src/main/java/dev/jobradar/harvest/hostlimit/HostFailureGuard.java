package dev.jobradar.harvest.hostlimit;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/**
 * Gives a host up for the rest of a run after it has failed a number of times in a row. A counter rather than
 * a circuit breaker: at one to three requests per source per day a sliding window never fills, and within a
 * run the counter is the whole mechanism (ADR-0019). Health across runs lives in Postgres instead.
 *
 * <p>Only failures of the host count — timeouts, refused connections, server errors, rate limiting. A request
 * the host answered with a client error or an oversized body says nothing about the host.
 */
@Component
public final class HostFailureGuard {

    private final int threshold;
    private final ConcurrentMap<RunId, ConcurrentMap<Host, Integer>> failuresByRun = new ConcurrentHashMap<>();

    public HostFailureGuard(HostLimitProperties properties) {
        this.threshold = properties.failureThreshold();
    }

    public boolean hasGivenUp(RunId run, Host host) {
        return failuresOf(run).getOrDefault(host, 0) >= threshold;
    }

    public void recordFailure(RunId run, Host host) {
        failuresOf(run).merge(host, 1, Integer::sum);
    }

    public void recordSuccess(RunId run, Host host) {
        failuresOf(run).remove(host);
    }

    // Runs are sequential, so the counters of earlier runs are dropped rather than kept for the process life.
    private ConcurrentMap<Host, Integer> failuresOf(RunId run) {
        failuresByRun.keySet().removeIf(other -> other.value() < run.value());
        return failuresByRun.computeIfAbsent(run, ignored -> new ConcurrentHashMap<>());
    }
}
