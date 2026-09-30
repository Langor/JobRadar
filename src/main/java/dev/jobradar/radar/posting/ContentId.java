package dev.jobradar.radar.posting;

/** Identity of one content version of a posting. */
public record ContentId(long value) {

    public ContentId {
        if (value <= 0) {
            throw new IllegalArgumentException("A content id is positive, was " + value);
        }
    }
}
