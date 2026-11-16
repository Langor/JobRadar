package dev.jobradar.radar.scan;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.harvest.run.FetchAttempts;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.adapter.Adapters;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.AttemptArchive;
import dev.jobradar.radar.adapter.BoardAdapter;
import dev.jobradar.radar.adapter.Collected;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadPages;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    private static final int REASONS_SHOWN = 2;
    private static final int UNREAD_NAMED = 20;
    private static final int ATTEMPTS_LOOKED_BACK = 30;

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
            if (listing.unreadPages().any()) {
                LOG.warn("Board {}: {}", board.key(), listing.unreadPages().summary(REASONS_SHOWN));
            }
            // Read after the commit that closed this attempt, so the row counts this read too.
            int truncated = applied.completeness() == Completeness.PARTIAL_TRUNCATED
                    ? attempts.truncatedInARow(board.source(), ATTEMPTS_LOOKED_BACK)
                    : 0;
            return new SourceOutcome(
                    board,
                    Optional.of(applied.outcome()),
                    applied.postings(),
                    applied.completeness().name().toLowerCase(Locale.ROOT)
                            + inARow(truncated)
                            + withheld(listing)
                            + unread(listing.unreadPages()),
                    listing.unreadPages().pages().size(),
                    named(board, listing.unreadPages()),
                    truncated);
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
     * network, so each posting ends with the content of the last page that described it. The postings are
     * interpreted once, after the last attempt: interpreting them after each one derived the same latest content
     * again for every attempt the archive holds, eleven times a posting on 16 November (ADR-0006 addendum).
     */
    public SourceOutcome replay(Board board, BoardAdapter adapter) {
        List<FetchAttempts.RecordedAttempt> recorded = attempts.recorded(board.source());
        if (recorded.isEmpty()) {
            return new SourceOutcome(board, Optional.empty(), 0, "never read", 0, List.of(), 0);
        }
        long started = System.nanoTime();
        int postings = 0;
        int unreadable = 0;
        UnreadPages unreadPages = UnreadPages.NONE;
        // Every posting any attempt showed, as its last attempt recorded it: one an earlier listing showed and the
        // later ones do not is interpreted too.
        Map<PostingId, Postings.Recorded> shown = new LinkedHashMap<>();
        for (FetchAttempts.RecordedAttempt attempt : recorded) {
            try {
                Listing listing = adapter.parse(board, archive.exchanges(attempt.attempt()));
                List<Postings.Recorded> read =
                        withinCommitLimit(() -> interpretation.replay(board, attempt.run(), listing));
                read.forEach(posting -> shown.put(posting.id(), posting));
                postings = read.size();
                unreadPages = listing.unreadPages();
            } catch (UnreadableListing e) {
                unreadable++;
                LOG.warn(
                        "Board {} could not be read again from run {}: {}",
                        board.key(),
                        attempt.run().value(),
                        e.getMessage());
            }
        }
        long replayed = System.nanoTime();
        withinCommitLimit(() -> {
            interpretation.understand(board, shown.values());
            return shown.size();
        });
        return new SourceOutcome(
                board,
                Optional.empty(),
                postings,
                "replayed " + recorded.size() + " attempt(s) in " + seconds(replayed - started) + " s"
                        + (unreadable == 0 ? "" : ", " + unreadable + " unreadable")
                        + ", interpreted " + shown.size() + " posting(s) in " + seconds(System.nanoTime() - replayed)
                        + " s"
                        + (unreadPages.any() ? "; in the last read: " + unreadPages.summary(REASONS_SHOWN) : ""),
                unreadPages.pages().size(),
                named(board, unreadPages),
                0);
    }

    // How long a part of a replay took, waiting for a commit's turn included: what a slow rebuild is made of.
    private static long seconds(long nanos) {
        return Duration.ofNanos(nanos).toSeconds();
    }

    // The pages by name, so that one that has never read can be opened and looked at: the count says a board is read
    // in part, and only the address says which posting stays undescribed. Those asked for longest come first.
    private List<SourceOutcome.Unread> named(Board board, UnreadPages pages) {
        if (!pages.any()) {
            return List.of();
        }
        Map<URI, Integer> asked = archive.askedInARow(
                board.source(),
                pages.pages().stream().map(UnreadPages.UnreadPage::address).toList(),
                ATTEMPTS_LOOKED_BACK);
        return pages.pages().stream()
                .map(page ->
                        new SourceOutcome.Unread(page.address(), page.reason(), asked.getOrDefault(page.address(), 0)))
                .sorted(Comparator.comparingInt(SourceOutcome.Unread::runsInARow)
                        .reversed()
                        .thenComparing(unread -> unread.address().toString()))
                .limit(UNREAD_NAMED)
                .toList();
    }

    // A listing cut short twice running is said beside the verdict: one such read is a bad day, a row of them a
    // listing whose end is not recognised. The count stops where the look back does, hence "or more".
    private static String inARow(int truncated) {
        if (truncated < 2) {
            return "";
        }
        return " in " + truncated + (truncated == ATTEMPTS_LOOKED_BACK ? " or more" : "") + " runs in a row";
    }

    // A posting the board counts and does not show is said beside the verdict, whichever way it turned it.
    private static String withheld(Listing listing) {
        int withheld = listing.withheld().size();
        return withheld == 0 ? "" : "; " + withheld + " posting(s) counted and not shown";
    }

    // A partial failure stays visible beside the verdict: pages that do not read hide no vacancy from the listing,
    // and hide their content from everything after it.
    private static String unread(UnreadPages pages) {
        return pages.any() ? "; " + pages.summary(REASONS_SHOWN) : "";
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
