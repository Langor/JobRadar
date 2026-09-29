package dev.jobradar.harvest.fetch;

import java.util.Objects;
import java.util.Optional;

/**
 * Validators echoed from an earlier response. Harvesting turns them into If-None-Match and If-Modified-Since,
 * which is why a request cannot set those headers itself: one path to a 304, not two.
 *
 * <p>The values come from a third-party response, so a line break in one is rejected rather than allowed to
 * smuggle a header into the next request.
 */
public record ConditionalValidators(Optional<String> etag, Optional<String> lastModified) {

    private static final ConditionalValidators NONE = new ConditionalValidators(Optional.empty(), Optional.empty());

    public ConditionalValidators {
        requireWellFormed("etag", etag);
        requireWellFormed("lastModified", lastModified);
    }

    public static ConditionalValidators none() {
        return NONE;
    }

    private static void requireWellFormed(String name, Optional<String> validator) {
        Objects.requireNonNull(validator, name);
        validator.ifPresent(value -> {
            if (value.isBlank() || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                throw new IllegalArgumentException(name + " validator is blank or contains a line break");
            }
        });
    }
}
