package dev.jobradar.harvest.run;

/** Identity of one attempt to read one source in one run. */
public record AttemptId(long value) {

    public AttemptId {
        if (value <= 0) {
            throw new IllegalArgumentException("An attempt id is positive, was " + value);
        }
    }
}
