package dev.jobradar.radar.interpretation;

/**
 * Seniority derived from a title or a provider field (ADR-0018). Ordered from least to most senior, so a rule
 * can ask whether one level is below another; {@code UNKNOWN} stands outside that order and never excludes
 * (invariant 4). {@code LEAD} covers staff and {@code PRINCIPAL} covers architect. Mirrors the vocabulary
 * radar.attribute accepts.
 */
public enum Seniority {
    INTERN,
    JUNIOR,
    MID,
    SENIOR,
    LEAD,
    PRINCIPAL,
    UNKNOWN
}
