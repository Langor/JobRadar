package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.archive.SnapshotId;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * What Harvesting reports for one request. A closed set, so a switch over it is checked for exhaustiveness by
 * the compiler and no case is handled by accident.
 *
 * <p>There is deliberately no response body here. The bytes are reachable only through the archive, so an
 * adapter cannot parse the in-flight response (ADR-0002, invariant 2). Whether a listing is complete, and so
 * {@code ok_full}, {@code ok_partial} and {@code parse_error}, is the adapter's verdict over a whole attempt,
 * not a property of a single request.
 */
public sealed interface FetchResult {

    /** A successful response whose body is now in the archive. */
    record Archived(SnapshotId snapshot, int httpStatus, ConditionalValidators validators) implements FetchResult {

        public Archived {
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(validators, "validators");
            if (httpStatus < 200 || httpStatus > 299) {
                throw new IllegalArgumentException("An archived response has a success status, was " + httpStatus);
            }
        }
    }

    /** 304: the previous snapshot still stands, and is referenced rather than copied (ADR-0003). */
    record NotModified(SnapshotId previousSnapshot) implements FetchResult {

        public NotModified {
            Objects.requireNonNull(previousSnapshot, "previousSnapshot");
        }
    }

    /** 404 or 410: an answer about the address, not a failure of transport. */
    record NotFound(int httpStatus) implements FetchResult {

        public NotFound {
            if (httpStatus != 404 && httpStatus != 410) {
                throw new IllegalArgumentException("Not found means 404 or 410, was " + httpStatus);
            }
        }
    }

    /** robots.txt disallows the address for this agent, so nothing was requested (ADR-0013). */
    record BlockedByRobots() implements FetchResult {}

    /**
     * robots.txt of this host could not be read and the host never answered it before, so RFC 9309 disallows
     * everything and nothing was requested. A failure to learn the policy, not a block (ADR-0013 addendum of
     * 2026-10-22).
     */
    record RobotsUnreadable(String host) implements FetchResult {

        public RobotsUnreadable {
            Objects.requireNonNull(host, "host");
        }
    }

    /** No usable response; {@code httpStatus} is empty when the exchange never produced one. */
    record Failed(FetchErrorKind kind, OptionalInt httpStatus, String detail) implements FetchResult {

        public Failed {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(httpStatus, "httpStatus");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /** Not attempted, because the host has already failed too often in this run (ADR-0019). */
    record Skipped() implements FetchResult {}
}
