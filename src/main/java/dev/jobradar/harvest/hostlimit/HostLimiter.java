package dev.jobradar.harvest.hostlimit;

import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.HostPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Component;

/**
 * A semaphore and a start schedule per host. Hand-written because the limit is keyed by host, which neither
 * the platform's concurrency annotation nor a resilience library does without a wrapper (ADR-0019).
 *
 * <p>The delay separates the starts of requests, so it holds whatever the concurrency. A host's semaphore is
 * sized by the policy it first meets; policies come from the registry and do not change within a run.
 */
@Component
public final class HostLimiter {

    private final Clock clock;
    private final Sleeper sleeper;
    private final ConcurrentMap<Host, HostSchedule> schedules = new ConcurrentHashMap<>();

    public HostLimiter(Clock clock, Sleeper sleeper) {
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /** A request to a host: runs when a permit is free and the host's delay has passed since the last start. */
    @FunctionalInterface
    public interface LimitedCall<T, E extends Exception> {

        T call() throws E;
    }

    public <T, E extends Exception> T run(Host host, HostPolicy policy, LimitedCall<T, E> call) throws E {
        HostSchedule schedule = schedules.computeIfAbsent(host, ignored -> new HostSchedule(policy.maxConcurrency()));
        try {
            schedule.permits.acquire();
        } catch (InterruptedException e) {
            throw interrupted(host, e);
        }
        try {
            Duration wait = schedule.reserveStart(clock.instant(), policy.delay());
            if (wait.isPositive()) {
                sleeper.sleep(wait);
            }
            return call.call();
        } catch (InterruptedException e) {
            throw interrupted(host, e);
        } finally {
            schedule.permits.release();
        }
    }

    /** Pushes the host's next start out, as a Retry-After asks, for every caller rather than one. */
    public void backOff(Host host, Duration pause) {
        schedules
                .computeIfAbsent(host, ignored -> new HostSchedule(1))
                .postpone(clock.instant().plus(pause));
    }

    private static CancellationException interrupted(Host host, InterruptedException cause) {
        Thread.currentThread().interrupt();
        CancellationException cancelled = new CancellationException("Interrupted while waiting for " + host);
        cancelled.initCause(cause);
        return cancelled;
    }

    private static final class HostSchedule {

        private final Semaphore permits;
        private Instant nextStart = Instant.MIN;

        HostSchedule(int maxConcurrency) {
            this.permits = new Semaphore(maxConcurrency, true);
        }

        synchronized Duration reserveStart(Instant now, Duration delay) {
            Instant start = nextStart.isAfter(now) ? nextStart : now;
            nextStart = start.plus(delay);
            return Duration.between(now, start);
        }

        synchronized void postpone(Instant until) {
            if (until.isAfter(nextStart)) {
                nextStart = until;
            }
        }
    }
}
