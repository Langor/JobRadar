package dev.jobradar.harvest.fetch;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FetchRequestTest {

    private static final URI BOARD = URI.create("https://boards.example.org/api/jobs");
    private static final FetchTimeouts TIMEOUTS =
            new FetchTimeouts(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ofSeconds(30));
    private static final byte[] NO_BODY = new byte[0];

    @Test
    void getCannotCarryABody() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(HttpMethod.GET, Map.of(), "{}".getBytes(UTF_8)))
                .withMessageContaining("GET cannot carry a body");
    }

    @Test
    void thePostBodyCannotBeChangedAfterConstruction() {
        byte[] query = "{\"limit\":20,\"offset\":0}".getBytes(UTF_8);
        FetchRequest request = request(HttpMethod.POST, Map.of("Content-Type", "application/json"), query);

        query[0] = 'x';
        request.body()[1] = 'y';

        assertThat(request.body()).asString(UTF_8).isEqualTo("{\"limit\":20,\"offset\":0}");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "User-Agent",
                "user-agent",
                "Accept-Encoding",
                "If-None-Match",
                "If-Modified-Since",
                "Host",
                "Content-Length"
            })
    void headersOwnedByHarvestingCannotBeSet(String name) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(HttpMethod.GET, Map.of(name, "value"), NO_BODY))
                .withMessageContaining("set by Harvesting");
    }

    @Test
    void headerNamesDifferingOnlyInCaseAreRejected() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        headers.put("accept", "text/html");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(HttpMethod.GET, headers, NO_BODY))
                .withMessageContaining("differing only in case");
    }

    @Test
    void aHeaderValueCannotSmuggleAnotherHeader() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(HttpMethod.GET, Map.of("Accept", "text/html\r\nX-Injected: 1"), NO_BODY));
    }

    @Test
    void headersKeepTheirOrderAndCannotBeChangedAfterConstruction() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        headers.put("Accept-Language", "en");
        FetchRequest request = request(HttpMethod.GET, headers, NO_BODY);

        headers.put("X-Late", "1");

        assertThat(request.headers())
                .containsExactly(entry("Accept", "application/json"), entry("Accept-Language", "en"));
        assertThatThrownBy(() -> request.headers().put("X-Late", "1"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/jobs", "ftp://boards.example.org/jobs", "mailto:jobs@example.org"})
    void theAddressMustBeAbsoluteHttp(String address) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new FetchRequest(
                        HttpMethod.GET,
                        URI.create(address),
                        Map.of(),
                        NO_BODY,
                        TIMEOUTS,
                        ConditionalValidators.none(),
                        true));
    }

    @Test
    void anAddressWithCredentialsIsRejectedWithoutEchoingThem() {
        URI withCredentials = URI.create("https://reader:secret@boards.example.org/jobs");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new FetchRequest(
                        HttpMethod.GET,
                        withCredentials,
                        Map.of(),
                        NO_BODY,
                        TIMEOUTS,
                        ConditionalValidators.none(),
                        true))
                .withMessageNotContaining("secret");
    }

    @Test
    void requestsForTheSameQueryAreEqual() {
        FetchRequest first = request(HttpMethod.POST, Map.of(), "{}".getBytes(UTF_8));
        FetchRequest second = request(HttpMethod.POST, Map.of(), "{}".getBytes(UTF_8));

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
    }

    private static FetchRequest request(HttpMethod method, Map<String, String> headers, byte[] body) {
        return new FetchRequest(method, BOARD, headers, body, TIMEOUTS, ConditionalValidators.none(), true);
    }
}
