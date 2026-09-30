package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.List;
import java.util.Objects;

/**
 * What one attempt at a board showed, read from the archive: the postings, and the adapter's verdict on whether
 * the listing was whole. Only a complete listing is evidence of absence (invariant 3).
 */
public record Listing(List<SeenPosting> postings, Completeness completeness) {

    public Listing {
        postings = List.copyOf(postings);
        Objects.requireNonNull(completeness, "completeness");
    }

    public static Listing complete(List<SeenPosting> postings) {
        return new Listing(postings, Completeness.COMPLETE);
    }

    /** A listing that by its nature shows only part of the board, such as the top of it. */
    public static Listing structurallyPartial(List<SeenPosting> postings) {
        return new Listing(postings, Completeness.PARTIAL_STRUCTURAL);
    }

    /** A listing that should have been whole but was cut short, such as by a page that failed. */
    public static Listing truncated(List<SeenPosting> postings) {
        return new Listing(postings, Completeness.PARTIAL_TRUNCATED);
    }
}
