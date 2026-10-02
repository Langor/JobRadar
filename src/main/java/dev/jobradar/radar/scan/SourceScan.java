package dev.jobradar.radar.scan;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.harvest.run.FetchAttempts;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.adapter.Adapters;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.AttemptArchive;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.adapter.Collected;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One board in one run, in the order ADR-0006 fixes: collect outside any transaction, so each exchange commits to
 * the archive on its own; parse from the archive; then apply the result in the source's interpretation commit. A
 * failing board ends with an outcome, never with an exception that stops the run.
 */
@Component
public class SourceScan {

    private static final Logger LOG = LoggerFactory.getLogger(SourceScan.class);

    private final Adapters adapters;
    private final AttemptArchive archive;
    private final FetchAttempts attempts;
    private final SourceInterpretation interpretation;
    // Boards run side by side, and an interpretation commit holds a connection while it derives every posting of its
    // board: under new rules a large board takes longer than the pool lets the others wait. So only so many commit
    // at once, and the rest wait here, without the pool's timeout, leaving connections for the intake commits.
    private final Semaphore interpreting;

    public SourceScan(
            Adapters adapters,
            AttemptArchive archive,
            FetchAttempts attempts,
            SourceInterpretation interpretation,
            @Value("${jobradar.scan.interpretations-at-once:4}") int interpretationsAtOnce) {
        this.adapters = adapters;
        this.archive = archive;
        this.attempts = attempts;
        this.interpretation = interpretation;
        if (interpretationsAtOnce < 1) {
            throw new IllegalArgumentException("At least one interpretation commit runs at a time");
        }
        this.interpreting = new Semaphore(interpretationsAtOnce, true);
    }

    public SourceOutcome scan(Board board, BoardAdapter adapter, RunId run) {
        try {
            Collected collected = adapter.collect(adapters.requests(board, run));
            if (collected instanceof Collected.Stopped stopped) {
                attempts.recordVerdict(run, board.source(), stopped.outcome(), Optional.empty());
                return SourceOutcome.of(board, stopped.outcome(), 0, stopped.detail());
            }
            Optional<AttemptId> attempt = attempts.find(run, board.source());
            if (attempt.isEmpty()) {
                // Nothing reached the archive, so there is no listing to read; the transport said why in its log.
                attempts.recordVerdict(run, board.source(), AttemptOutcome.TRANSIENT_ERROR, Optional.empty());
                return SourceOutcome.of(board, AttemptOutcome.TRANSIENT_ERROR, 0, "no exchange was recorded");
            }
            List<ArchivedExchange> exchanges = archive.exchanges(attempt.get());
            Listing listing = adapter.parse(board, exchanges);
            boolean unchanged = !exchanges.isEmpty() && exchanges.stream().allMatch(ArchivedExchange::notModified);
            Instant observedAt = observedAt(exchanges);
            SourceInterpretation.Applied applied = withinCommitLimit(
                    () -> interpretation.apply(board, run, attempt.get(), observedAt, listing, unchanged));
            return SourceOutcome.of(
                    board,
                    applied.outcome(),
                    applied.postings(),
                    listing.completeness().name().toLowerCase(Locale.ROOT));
        } catch (UnreadableListing e) {
            LOG.warn("Board {} could not be read: {}", board.key(), e.getMessage());
            attempts.recordVerdict(run, board.source(), AttemptOutcome.PARSE_ERROR, Optional.empty());
            return SourceOutcome.of(board, AttemptOutcome.PARSE_ERROR, 0, e.getMessage());
        } catch (RuntimeException e) {
            // A defect rather than a board that changed; the board still ends with an outcome, and the trace is kept.
            LOG.error("Board {} failed", board.key(), e);
            attempts.recordVerdict(run, board.source(), AttemptOutcome.PARSE_ERROR, Optional.empty());
            return SourceOutcome.of(board, AttemptOutcome.PARSE_ERROR, 0, "failed: " + e);
        }
    }

    /**
     * Re-reads every recorded attempt of the board with its adapter as it is now, oldest first and without the
     * network, so each posting ends with the content of the last page that described it.
     */
    public SourceOutcome replay(Board board, BoardAdapter adapter) {
        List<FetchAttempts.RecordedAttempt> recorded = attempts.recorded(board.source());
        if (recorded.isEmpty()) {
            return new SourceOutcome(board, Optional.empty(), 0, "never read");
        }
        int postings = 0;
        int unreadable = 0;
        for (FetchAttempts.RecordedAttempt attempt : recorded) {
            try {
                Listing listing = adapter.parse(board, archive.exchanges(attempt.attempt()));
                postings = withinCommitLimit(() -> interpretation.replay(board, attempt.run(), listing));
            } catch (UnreadableListing e) {
                unreadable++;
                LOG.warn(
                        "Board {} could not be read again from run {}: {}",
                        board.key(),
                        attempt.run().value(),
                        e.getMessage());
            }
        }
        return new SourceOutcome(
                board,
                Optional.empty(),
                postings,
                "replayed " + recorded.size() + " attempt(s)"
                        + (unreadable == 0 ? "" : ", " + unreadable + " unreadable"));
    }

    private <T> T withinCommitLimit(Supplier<T> commit) {
        try {
            interpreting.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for an interpretation commit", e);
        }
        try {
            return commit.get();
        } finally {
            interpreting.release();
        }
    }

    // When the listing was true: the last answer of the attempt, not the moment it was processed (ADR-0003).
    private static Instant observedAt(List<ArchivedExchange> exchanges) {
        return exchanges.stream()
                .map(ArchivedExchange::receivedAt)
                .max(Comparator.naturalOrder())
                .orElseThrow(() -> new UnreadableListing("An attempt with no answered request"));
    }
}
