package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.run.AttemptOutcome;
import java.util.Objects;

/** What one request of a collection came to, with the body read back from the archive when there is one. */
public sealed interface Fetched {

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
