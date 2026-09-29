package dev.jobradar.harvest.source;

/** Identity of a pollable address in the source registry. */
public record SourceId(long value) {

    public SourceId {
        if (value <= 0) {
            throw new IllegalArgumentException("A source id is positive, was " + value);
        }
    }
}
