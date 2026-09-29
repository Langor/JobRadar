package dev.jobradar.harvest.fetch;

import java.net.http.HttpHeaders;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/** One HTTP exchange, before anything is archived or recorded. */
sealed interface Exchange {

    Duration took();

    /** The host answered. The body is kept only for a 2xx, decompressed, and within the cap. */
    record Answered(
            int status, HttpHeaders headers, byte[] body, Instant requestedAt, Instant receivedAt, Duration took)
            implements Exchange {

        public Answered {
            Objects.requireNonNull(headers, "headers");
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(requestedAt, "requestedAt");
            Objects.requireNonNull(receivedAt, "receivedAt");
            Objects.requireNonNull(took, "took");
            body = body.clone();
        }

        @Override
        public byte[] body() {
            return body.clone();
        }

        Optional<String> header(String name) {
            return headers.firstValue(name);
        }

        boolean isRedirect() {
            return switch (status) {
                case 301, 302, 303, 307, 308 -> header("Location").isPresent();
                default -> false;
            };
        }
    }

    /** No usable answer; a status only when the host answered with a body that could not be used. */
    record Unanswered(FetchErrorKind kind, OptionalInt status, String detail, Duration took) implements Exchange {

        public Unanswered {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(detail, "detail");
            Objects.requireNonNull(took, "took");
        }
    }
}
