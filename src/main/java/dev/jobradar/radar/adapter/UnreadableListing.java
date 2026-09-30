package dev.jobradar.radar.adapter;

import java.io.Serial;

/**
 * A listing whose structure the adapter does not recognise: a parse error, never an empty board (ADR-0013 §3,
 * invariant 11). An empty listing is evidence of disappearance, so failing quietly would bury live vacancies.
 */
public class UnreadableListing extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnreadableListing(String message) {
        super(message);
    }

    public UnreadableListing(String message, Throwable cause) {
        super(message, cause);
    }
}
