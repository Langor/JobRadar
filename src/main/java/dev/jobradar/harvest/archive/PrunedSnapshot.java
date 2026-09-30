package dev.jobradar.harvest.archive;

import java.io.Serial;

/** A snapshot whose body the retention window has removed: its metadata stands, its bytes are gone. */
public class PrunedSnapshot extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PrunedSnapshot(SnapshotId id) {
        super("The body of snapshot " + id.value() + " is past the retention window and no longer kept");
    }
}
