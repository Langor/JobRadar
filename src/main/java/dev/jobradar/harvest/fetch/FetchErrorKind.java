package dev.jobradar.harvest.fetch;

/**
 * Why a request produced no usable response. An enumeration rather than free text, so that failures can be
 * counted by kind; the three timeout kinds mirror {@link FetchTimeouts}, and a body over the configured cap is
 * refused before it can exhaust the heap.
 */
public enum FetchErrorKind {
    CONNECT_TIMEOUT,
    RESPONSE_TIMEOUT,
    TOTAL_TIMEOUT,
    CONNECTION_FAILED,
    RATE_LIMITED,
    SERVER_ERROR,
    CLIENT_ERROR,
    BODY_TOO_LARGE
}
