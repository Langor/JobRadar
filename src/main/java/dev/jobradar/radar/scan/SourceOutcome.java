package dev.jobradar.radar.scan;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.company.Board;
import java.util.Objects;
import java.util.Optional;

/**
 * How one board fared in a run, for the log and for the coverage section of the report.
 *
 * @param outcome empty when the board was not polled, because no adapter reads it yet
 * @param postings how many postings its listing showed
 * @param detail why it failed, or what was notable
 * @param unreadPages how many of the posting pages it read described no posting: a partial failure
 */
public record SourceOutcome(
        Board board, Optional<AttemptOutcome> outcome, int postings, String detail, int unreadPages) {

    public SourceOutcome {
        Objects.requireNonNull(board, "board");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(detail, "detail");
    }

    static SourceOutcome notPolled(Board board) {
        return new SourceOutcome(board, Optional.empty(), 0, "no adapter reads this board yet", 0);
    }

    static SourceOutcome of(Board board, AttemptOutcome outcome, int postings, String detail) {
        return of(board, outcome, postings, detail, 0);
    }

    static SourceOutcome of(Board board, AttemptOutcome outcome, int postings, String detail, int unreadPages) {
        return new SourceOutcome(board, Optional.of(outcome), postings, detail, unreadPages);
    }
}
