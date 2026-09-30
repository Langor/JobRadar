package dev.jobradar.radar.scan;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.harvest.run.FetchAttempts;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.presence.Presence;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The interpretation commit of one source (ADR-0006): postings, content versions, observations, derived
 * attributes and scores, and the adapter's verdict, all or nothing. The intake committed before this began, so a
 * failure here rolls back only what is recomputable from the archive.
 *
 * <p>A component of its own because the run calls it once per source and each call must be its own transaction:
 * a loop calling a transactional method of its own class would bypass the proxy and get none.
 */
@Component
public class SourceInterpretation {

    private final Postings postings;
    private final Presence presence;
    private final Understanding understanding;
    private final FetchAttempts attempts;

    public SourceInterpretation(
            Postings postings, Presence presence, Understanding understanding, FetchAttempts attempts) {
        this.postings = postings;
        this.presence = presence;
        this.understanding = understanding;
        this.attempts = attempts;
    }

    /** Applies what an attempt of this run showed, and closes the attempt with the adapter's verdict. */
    @Transactional
    public Applied apply(
            Board board, RunId run, AttemptId attempt, Instant observedAt, Listing listing, boolean unchanged) {
        List<Postings.Recorded> recorded = postings.record(board.id(), run, listing.postings());
        boolean complete = listing.completeness() == Completeness.COMPLETE;
        presence.observe(
                board.id(),
                attempt,
                observedAt,
                recorded.stream().map(Postings.Recorded::id).toList(),
                complete);
        understanding.understand(board, recorded);
        AttemptOutcome outcome =
                unchanged ? AttemptOutcome.NOT_MODIFIED : complete ? AttemptOutcome.OK_FULL : AttemptOutcome.OK_PARTIAL;
        attempts.recordVerdict(run, board.source(), outcome, Optional.of(listing.completeness()));
        return new Applied(outcome, recorded.size());
    }

    /**
     * Applies an old attempt again after its adapter changed: postings and content only. Presence is not
     * touched, because the attempt was already counted when it ran.
     */
    @Transactional
    public int replay(Board board, RunId run, Listing listing) {
        List<Postings.Recorded> recorded = postings.record(board.id(), run, listing.postings());
        understanding.understand(board, recorded);
        return recorded.size();
    }

    /** The verdict an attempt was closed with, and how many postings its listing showed. */
    public record Applied(AttemptOutcome outcome, int postings) {}
}
