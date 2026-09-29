package dev.jobradar.harvest.run;

/**
 * How much of a listing an attempt saw. Only a complete listing is evidence of absence (invariant 3); a
 * structurally partial source never is, and a truncated one failed part-way.
 */
public enum Completeness {
    COMPLETE,
    PARTIAL_STRUCTURAL,
    PARTIAL_TRUNCATED
}
