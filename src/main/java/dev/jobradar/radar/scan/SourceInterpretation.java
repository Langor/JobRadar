package dev.jobradar.radar.scan;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.harvest.run.FetchAttempts;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.Withheld;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.presence.Presence;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
        // A listing that counts a posting it does not show is whole for the others only when that posting is known
        // for which it is; one that could be any posting leaves every absence unproven (invariant 3).
        Optional<Set<PostingId>> withheld =
                named(listing.withheld(), postings.known(board.id()).values());
        Completeness completeness = withheld.isPresent() ? listing.completeness() : Completeness.PARTIAL_TRUNCATED;
        boolean complete = completeness == Completeness.COMPLETE;
        presence.observe(board.id(), attempt, observedAt, recorded, complete, withheld.orElse(Set.of()));
        understanding.understand(board, recorded);
        AttemptOutcome outcome =
                unchanged ? AttemptOutcome.NOT_MODIFIED : complete ? AttemptOutcome.OK_FULL : AttemptOutcome.OK_PARTIAL;
        attempts.recordVerdict(run, board.source(), outcome, Optional.of(completeness));
        return new Applied(outcome, recorded.size(), completeness);
    }

    /**
     * The postings of a board that a listing withholds, each named by exactly one withheld record; empty when a
     * record names no posting the board is known to hold, or more than one. Nothing is guessed (invariant 13): what a
     * record says is tested against identifiers already recorded, and a record that fits none of them, as one of a
     * posting never seen would, settles nothing.
     */
    static Optional<Set<PostingId>> named(List<Withheld> withheld, Collection<Postings.Known> known) {
        Set<PostingId> named = new HashSet<>();
        for (Withheld one : withheld) {
            List<PostingId> fitting = known.stream()
                    .filter(posting -> one.names(posting.externalId()))
                    .map(Postings.Known::id)
                    .toList();
            if (fitting.size() != 1) {
                return Optional.empty();
            }
            named.add(fitting.getFirst());
        }
        return Optional.of(named);
    }

    /**
     * Applies an old attempt again after its adapter changed: postings and content only. Presence is not
     * touched, because the attempt was already counted when it ran, and nothing is interpreted yet: what a posting
     * says is read from its latest content, which only the last attempt settles (ADR-0006 addendum of 2026-11-16).
     */
    @Transactional
    public List<Postings.Recorded> replay(Board board, RunId run, Listing listing) {
        return postings.record(board.id(), run, listing.postings());
    }

    /** Interprets and scores the postings a board's replayed attempts recorded, each from its latest content. */
    @Transactional
    public void understand(Board board, Collection<Postings.Recorded> recorded) {
        understanding.understand(board, List.copyOf(recorded));
    }

    /**
     * The verdict an attempt was closed with, and how many postings its listing showed.
     *
     * @param completeness the listing's completeness as the attempt was closed with it, which is the adapter's unless
     *     the listing withheld a posting that could not be told
     */
    public record Applied(AttemptOutcome outcome, int postings, Completeness completeness) {}
}
