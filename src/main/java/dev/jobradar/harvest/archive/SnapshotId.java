package dev.jobradar.harvest.archive;

/**
 * Identity of an archived response body. The body is addressed by its hash; this id is how everything else
 * refers to it (ADR-0003).
 */
public record SnapshotId(long value) {

    public SnapshotId {
        if (value <= 0) {
            throw new IllegalArgumentException("A snapshot id is positive, was " + value);
        }
    }
}
