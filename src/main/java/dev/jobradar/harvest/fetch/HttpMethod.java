package dev.jobradar.harvest.fetch;

/**
 * GET for feeds and pages, POST for sources whose public board is a query API (ADR-0022). Another method is a
 * new constant, not a change to the boundary.
 */
public enum HttpMethod {
    GET,
    POST;

    boolean permitsBody() {
        return this == POST;
    }
}
