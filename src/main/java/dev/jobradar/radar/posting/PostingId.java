package dev.jobradar.radar.posting;

/** Identity of a posting: one board's posting under the provider's identifier (ADR-0004). */
public record PostingId(long value) {

    public PostingId {
        if (value <= 0) {
            throw new IllegalArgumentException("A posting id is positive, was " + value);
        }
    }
}
