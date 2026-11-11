package dev.jobradar.radar.search;

/**
 * The search engine did not answer, or refused what it was asked. Collection and history do not depend on it
 * (ADR-0007): whoever catches this says search is behind and carries on.
 */
public class SearchUnavailable extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SearchUnavailable(String message, Throwable cause) {
        super(message, cause);
    }

    public SearchUnavailable(String message) {
        super(message);
    }
}
