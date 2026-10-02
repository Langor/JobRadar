package dev.jobradar.radar.notify;

import dev.jobradar.harvest.run.RunId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * What a digest says of the run it follows.
 *
 * @param boards how many boards the run polled
 * @param failed the keys of the boards it could not read
 */
public record RunSummary(RunId run, Instant finishedAt, int boards, List<String> failed) {

    public RunSummary {
        Objects.requireNonNull(run, "run");
        Objects.requireNonNull(finishedAt, "finishedAt");
        failed = List.copyOf(failed);
    }
}
