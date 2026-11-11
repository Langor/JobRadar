package dev.jobradar.radar.scan;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.company.Board;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * How one board fared in a run, for the log and for the coverage section of the report.
 *
 * @param outcome empty when the board was not polled, because no adapter reads it yet
 * @param postings how many postings its listing showed
 * @param detail why it failed, or what was notable
 * @param unreadPages how many of the posting pages it read described no posting: a partial failure
 * @param unread those pages by name, the ones asked for longest first, no more than the report shows of one board
 * @param truncatedInARow in how many of the board's latest reads in a row, this one included, its listing was cut
 *     short; zero when this read was not
 */
public record SourceOutcome(
        Board board,
        Optional<AttemptOutcome> outcome,
        int postings,
        String detail,
        int unreadPages,
        List<Unread> unread,
        int truncatedInARow) {

    public SourceOutcome {
        Objects.requireNonNull(board, "board");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(detail, "detail");
        unread = List.copyOf(unread);
    }

    /**
     * A posting page that described no posting.
     *
     * @param reason why, as the listing gave it
     * @param runsInARow in how many of the board's latest reads in a row the page was asked for: above one, it has
     *     described no posting in any of them
     */
    public record Unread(URI address, String reason, int runsInARow) {

        public Unread {
            Objects.requireNonNull(address, "address");
            Objects.requireNonNull(reason, "reason");
        }
    }

    static SourceOutcome notPolled(Board board) {
        return new SourceOutcome(board, Optional.empty(), 0, "no adapter reads this board yet", 0, List.of(), 0);
    }

    static SourceOutcome of(Board board, AttemptOutcome outcome, int postings, String detail) {
        return new SourceOutcome(board, Optional.of(outcome), postings, detail, 0, List.of(), 0);
    }
}
