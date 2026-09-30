package dev.jobradar.harvest.source;

import java.util.Objects;

/** What registering a declaration did to the registry, so an import can report what it changed. */
public record SourceRegistration(SourceId source, Change change) {

    public SourceRegistration {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(change, "change");
    }

    public enum Change {
        INSERTED,
        UPDATED,
        UNCHANGED
    }
}
