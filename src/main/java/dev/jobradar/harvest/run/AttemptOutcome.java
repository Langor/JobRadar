package dev.jobradar.harvest.run;

/**
 * The verdict on a whole attempt. The full, partial and parse-error outcomes are the adapter's, because only
 * the adapter knows whether a listing is complete (ADR-0002, ADR-0005); the others restate what the transport
 * reported.
 */
public enum AttemptOutcome {
    OK_FULL(Health.SUCCEEDED),
    OK_PARTIAL(Health.SUCCEEDED),
    NOT_MODIFIED(Health.SUCCEEDED),
    NOT_FOUND(Health.FAILED),
    BLOCKED_BY_ROBOTS(Health.FAILED),
    TRANSIENT_ERROR(Health.FAILED),
    PARSE_ERROR(Health.FAILED),
    // Not tried at all, so it says nothing about the source.
    SKIPPED(Health.UNCHANGED);

    enum Health {
        SUCCEEDED,
        FAILED,
        UNCHANGED
    }

    private final Health health;

    AttemptOutcome(Health health) {
        this.health = health;
    }

    public boolean succeeded() {
        return health == Health.SUCCEEDED;
    }

    Health health() {
        return health;
    }
}
