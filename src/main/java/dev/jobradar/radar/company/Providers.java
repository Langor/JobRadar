package dev.jobradar.radar.company;

import java.net.URI;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What the adapters know about the ways a board can be read. The import treats a provider as an opaque word and
 * asks here whether it names something the design can read; the answer, and every provider name, lives with the
 * adapters (ADR-0011 rule 3). Declared here and implemented there, so the adapters may depend on boards and this
 * package never on them.
 */
public interface Providers {

    /**
     * The traits of reading a listing of this kind through this provider, or through the generic reader of the
     * kind when no provider is named; empty when the design does not know how.
     */
    Optional<Traits> traits(ExtractionKind kind, String provider);

    /** Every provider the design can read, for a message that names the alternatives. */
    Set<String> known();

    /**
     * The board a posting's address belongs to, when the address is one a provider the design reads gives its
     * postings: a board a copy points to, which could be configured. Read from the address as written, never guessed
     * (invariant 13).
     */
    Optional<BoardAt> boardAt(URI address);

    /**
     * A board an address belongs to.
     *
     * @param slug the board's identifier at its provider, as the configuration names it
     */
    record BoardAt(String provider, String slug) {

        public BoardAt {
            Objects.requireNonNull(provider, "provider");
            Objects.requireNonNull(slug, "slug");
        }
    }

    /**
     * @param declaresComplete whether a listing read this way can enumerate every open vacancy it covers, so that
     *     absence from it is evidence (ADR-0013 §4, invariant 3). A board may declare itself less complete than
     *     this, never more.
     * @param datedByFirstReading whether a posting read this way, which states no publication date, is dated by the
     *     run that first listed it: a listing that never states a date and is read whole every run (the owner's
     *     decision of 2026-11-25, ADR-0016 addendum of that date)
     */
    record Traits(boolean declaresComplete, boolean datedByFirstReading) {

        public Traits(boolean declaresComplete) {
            this(declaresComplete, false);
        }
    }
}
