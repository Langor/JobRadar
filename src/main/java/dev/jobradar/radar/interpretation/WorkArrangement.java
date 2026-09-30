package dev.jobradar.radar.interpretation;

/**
 * Where the work is done. The geography a remote permission covers is a separate attribute, remote scope,
 * because "Remote - US" is remote and still out of reach from Romania (ADR-0018). Mirrors radar.attribute.
 */
public enum WorkArrangement {
    ONSITE,
    HYBRID,
    REMOTE,
    UNKNOWN
}
