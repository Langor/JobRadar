package dev.jobradar.radar.company;

/** Identity of a board, the domain view of one harvest source. */
public record BoardId(long value) {

    public BoardId {
        if (value <= 0) {
            throw new IllegalArgumentException("A board id is positive, was " + value);
        }
    }
}
