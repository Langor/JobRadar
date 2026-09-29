package dev.jobradar.harvest.fetch;

/**
 * Why a request produced no usable response. An enumeration rather than free text, so that failures can be
 * counted by kind; the three timeout kinds mirror {@link FetchTimeouts}.
 */
public enum FetchErrorKind {
    CONNECT_TIMEOUT,
    RESPONSE_TIMEOUT,
    TOTAL_TIMEOUT,
    CONNECTION_FAILED,
    RATE_LIMITED,
    SERVER_ERROR,
    CLIENT_ERROR
}
