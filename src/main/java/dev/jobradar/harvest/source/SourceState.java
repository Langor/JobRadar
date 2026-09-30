package dev.jobradar.harvest.source;

/**
 * Whether a source is polled, and if not, why (ADR-0014). The state is declared by a person through the
 * configuration; the fetcher records its robots.txt verdict beside it and never changes it, because a robots.txt
 * can change back. Mirrors harvest.source.state.
 */
public enum SourceState {
    /** Examined and not connected; the source says why in its verdict. */
    CANDIDATE,
    ACTIVE,
    DISABLED,
    BLOCKED_BY_ROBOTS,
    CLOSED
}
