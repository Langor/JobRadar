package dev.jobradar.harvest.fetch;

import java.time.Duration;
import java.util.Map;
import org.springframework.util.unit.DataSize;

/** Settings for transport tests: a small body cap, and retries that wait milliseconds rather than seconds. */
final class FetchSettings {

    static final DataSize BODY_CAP = DataSize.ofKilobytes(4);

    // Recorded by the harness's sleeper, never slept.
    static final Duration RATE_LIMITED_PAUSE = Duration.ofSeconds(30);

    static final FetchTimeouts QUICK =
            new FetchTimeouts(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(3));

    private FetchSettings() {}

    static FetchProperties properties() {
        return new FetchProperties(
                BODY_CAP,
                5,
                new FetchProperties.Retry(
                        2,
                        Duration.ofMillis(1),
                        1.0,
                        Duration.ofMillis(5),
                        Duration.ZERO,
                        Duration.ofSeconds(60),
                        RATE_LIMITED_PAUSE),
                new FetchProperties.RobotsTimeouts(
                        Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(3)));
    }

    static FetchRequest get(String url) {
        return get(url, true);
    }

    static FetchRequest get(String url, boolean retryable) {
        return new FetchRequest(
                HttpMethod.GET,
                java.net.URI.create(url),
                Map.of(),
                new byte[0],
                QUICK,
                ConditionalValidators.none(),
                retryable);
    }
}
