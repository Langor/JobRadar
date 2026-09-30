package dev.jobradar.radar.interpretation;

/** Identity of one immutable version of a rule set; every derived result names the versions it was computed with. */
public record RuleSetVersionId(long value) {

    public RuleSetVersionId {
        if (value <= 0) {
            throw new IllegalArgumentException("A rule set version id is positive, was " + value);
        }
    }
}
