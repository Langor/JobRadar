package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.run.AttemptOutcome;
import java.util.Objects;

/**
 * How collecting a board ended: with its listing in the archive and ready to parse, or stopped before there was a
 * listing, with the outcome the attempt gets.
 */
public sealed interface Collected {

    Collected READY = new Ready();

    static Collected stopped(Fetched.Refused refused) {
        return new Stopped(refused.outcome(), refused.detail());
    }

    record Ready() implements Collected {}

    record Stopped(AttemptOutcome outcome, String detail) implements Collected {

        public Stopped {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(detail, "detail");
        }
    }
}
