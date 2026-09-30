package dev.jobradar.radar.company;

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
     * @param declaresComplete whether a listing read this way can enumerate every open vacancy it covers, so that
     *     absence from it is evidence (ADR-0013 §4, invariant 3). A board may declare itself less complete than
     *     this, never more.
     */
    record Traits(boolean declaresComplete) {}
}
