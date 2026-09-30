package dev.jobradar.radar.adapter;

import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import java.util.List;
import java.util.Optional;

/**
 * Everything one provider's listings need, in one place (ADR-0002): which requests to make, how many pages, and
 * how to read what came back. Collecting and parsing are separate on purpose. Collecting asks Harvesting for pages
 * and may read what it archived to plan the next requests; parsing reads only the archive, so parsing an attempt
 * from a month ago is the same code as parsing one from a minute ago (invariant 2).
 */
public interface BoardAdapter {

    /** Whether this adapter reads boards of this kind through this provider, or the kind's generic reader. */
    boolean reads(ExtractionKind kind, Optional<String> provider);

    /** Requests the board's listing and whatever pages it plans from it. Never inside a database transaction. */
    Collected collect(BoardRequests requests);

    /**
     * Reads the attempt's exchanges into postings and a verdict on completeness. A structure it does not
     * recognise is an {@link UnreadableListing}, never an empty listing (invariant 11).
     */
    Listing parse(Board board, List<ArchivedExchange> exchanges);
}
