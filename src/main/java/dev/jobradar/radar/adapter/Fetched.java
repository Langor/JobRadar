package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.fetch.FetchResult;
import dev.jobradar.harvest.run.AttemptOutcome;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;

/** What one request of a collection came to, with the body read back from the archive when there is one. */
public sealed interface Fetched {

    /** What Harvesting's answer to a request comes to, with any body read back from the archive. */
    static Fetched of(FetchResult result, URI url, AttemptArchive archive) {
        return switch (result) {
            case FetchResult.Archived archived -> new Received(archive.body(archived.snapshot(), url), false);
            case FetchResult.NotModified notModified ->
                new Received(archive.body(notModified.previousSnapshot(), url), true);
            case FetchResult.NotFound notFound -> new Absent(notFound.httpStatus());
            case FetchResult.BlockedByRobots blocked ->
                new Refused(AttemptOutcome.BLOCKED_BY_ROBOTS, "robots.txt disallows " + url);
            case FetchResult.RobotsUnreadable unreadable ->
                new Refused(
                        AttemptOutcome.TRANSIENT_ERROR,
                        "robots.txt of " + unreadable.host() + " could not be read, which disallows everything there"
                                + " until it can (RFC 9309)");
            case FetchResult.Failed failed ->
                new Refused(
                        AttemptOutcome.TRANSIENT_ERROR,
                        failed.kind().name().toLowerCase(Locale.ROOT) + ": " + failed.detail());
            case FetchResult.Skipped skipped ->
                new Refused(AttemptOutcome.SKIPPED, "the host failed too often in this run");
        };
    }

    /** A body: fresh, or the previous one when the server answered 304. */
    record Received(Body body, boolean notModified) implements Fetched {

        public Received {
            Objects.requireNonNull(body, "body");
        }
    }

    /** 404 or 410: an answer about this address. */
    record Absent(int status) implements Fetched {}

    /** No usable answer, with the outcome an attempt that stopped here would have. */
    record Refused(AttemptOutcome outcome, String detail) implements Fetched {

        public Refused {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(detail, "detail");
        }
    }
}
