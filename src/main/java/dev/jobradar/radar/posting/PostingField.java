package dev.jobradar.radar.posting;

/**
 * A structured field a provider states about a posting, kept as the provider wrote it. Interpretation reads these
 * beside the text, each with the precedence its attribute rules declare (ADR-0018): an ATS's {@code FULL_TIME}
 * for a twelve-month contract is why a field does not simply win.
 */
public enum PostingField {
    /** Such as {@code Full-time}, {@code FULL_TIME}, {@code Contract}. */
    EMPLOYMENT_TYPE,
    /** Such as {@code hybrid}, {@code onsite}, {@code remote}, {@code TELECOMMUTE}. */
    WORKPLACE,
    /** A provider's own seniority or experience level. */
    SENIORITY,
    /** A department, team or category the provider files the posting under. */
    DEPARTMENT,
    /** Where a remote posting may be taken from, as the provider names it. */
    REMOTE_SCOPE,
    /**
     * The identifier a posting's page states for it, such as a requisition number. Kept with the posting rather than
     * in its content, for linking to read (ADR-0004 addendum of 2026-10-05); never a reason for a new content version.
     */
    IDENTIFIER
}
