package dev.jobradar.harvest.fetch;

import java.time.Duration;
import java.util.Objects;

/**
 * The three timeouts of one request, as named in the ADR-0022 addendum: {@code connect} bounds the TCP and TLS
 * handshake, {@code response} the wait for response headers, {@code total} the whole exchange including the
 * body. The first two must fit inside the third, or they would never fire.
 */
public record FetchTimeouts(Duration connect, Duration response, Duration total) {

    public FetchTimeouts {
        requirePositive("connect", connect);
        requirePositive("response", response);
        requirePositive("total", total);
        if (connect.compareTo(total) > 0 || response.compareTo(total) > 0) {
            throw new IllegalArgumentException(
                    "connect " + connect + " and response " + response + " must fit inside total " + total);
        }
    }

    private static void requirePositive(String name, Duration timeout) {
        Objects.requireNonNull(timeout, name);
        if (!timeout.isPositive()) {
            throw new IllegalArgumentException(name + " timeout must be positive, was " + timeout);
        }
    }
}
