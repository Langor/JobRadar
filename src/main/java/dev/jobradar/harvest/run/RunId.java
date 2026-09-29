package dev.jobradar.harvest.run;

/** Identity of a run. Runs are counted rather than timed: watermarks are expressed in run ids (invariant 10). */
public record RunId(long value) {

    public RunId {
        if (value <= 0) {
            throw new IllegalArgumentException("A run id is positive, was " + value);
        }
    }
}
