package dev.jobradar.radar.interpretation;

/**
 * The four kinds of engagement of ADR-0018, plus unknown. Fixed-term employment and a B2B contract are
 * different things, so a bonus for one does not apply to the other. Mirrors radar.attribute.
 */
public enum EmploymentType {
    PERMANENT,
    FIXED_TERM,
    B2B,
    INTERNSHIP,
    UNKNOWN
}
