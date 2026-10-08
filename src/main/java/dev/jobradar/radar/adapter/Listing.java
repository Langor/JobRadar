package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.List;
import java.util.Objects;

/**
 * What one attempt at a board showed, read from the archive: the postings, and the adapter's verdict on whether
 * the listing was whole. Only a complete listing is evidence of absence (invariant 3).
 *
 * @param unreadPages the posting pages that described no posting, for a board that reads a page per posting
 */
public record Listing(List<SeenPosting> postings, Completeness completeness, UnreadPages unreadPages) {

    public Listing {
        postings = List.copyOf(postings);
        Objects.requireNonNull(completeness, "completeness");
        Objects.requireNonNull(unreadPages, "unreadPages");
    }

    public static Listing complete(List<SeenPosting> postings) {
        return new Listing(postings, Completeness.COMPLETE, UnreadPages.NONE);
    }

    /** A listing that by its nature shows only part of the board, such as the top of it. */
    public static Listing structurallyPartial(List<SeenPosting> postings) {
        return new Listing(postings, Completeness.PARTIAL_STRUCTURAL, UnreadPages.NONE);
    }

    /** A listing that should have been whole but was cut short, such as by a page that failed. */
    public static Listing truncated(List<SeenPosting> postings) {
        return new Listing(postings, Completeness.PARTIAL_TRUNCATED, UnreadPages.NONE);
    }

    public Listing withUnreadPages(UnreadPages pages) {
        return new Listing(postings, completeness, pages);
    }
}
