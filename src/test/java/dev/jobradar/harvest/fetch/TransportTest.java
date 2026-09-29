package dev.jobradar.harvest.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import dev.jobradar.harvest.UserAgent;
import dev.jobradar.harvest.fetch.Exchange.Answered;
import dev.jobradar.harvest.fetch.Exchange.Unanswered;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The three timeouts and the body rules of one exchange, against WireMock and local sockets (ADR-0012). Nothing
 * here leaves the loopback interface.
 */
class TransportTest {

    // Compression is set per response here, so WireMock must not compress on its own.
    @RegisterExtension
    static final WireMockExtension SERVER = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().gzipDisabled(true))
            .build();

    private final HttpClients clients = new HttpClients();
    private final Transport transport = new Transport(clients, Clock.systemUTC(), FetchSettings.properties());

    @AfterEach
    void closeClients() {
        clients.close();
    }

    @Test
    void theConnectTimeoutCoversTheTlsHandshake() throws IOException {
        // A server that accepts the connection and never speaks: TCP succeeds, TLS never completes.
        try (ServerSocket silent = new ServerSocket(0)) {
            List<Socket> held = new ArrayList<>();
            Thread acceptor = Thread.ofVirtual().start(() -> acceptForever(silent, held));
            FetchRequest request = request(
                    "https://localhost:" + silent.getLocalPort() + "/jobs",
                    new FetchTimeouts(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofSeconds(10)));

            Exchange exchange = transport.exchange(request);

            assertThat(exchange).isInstanceOfSatisfying(Unanswered.class, unanswered -> {
                assertThat(unanswered.kind()).isEqualTo(FetchErrorKind.CONNECT_TIMEOUT);
                assertThat(unanswered.took()).isLessThan(Duration.ofSeconds(5));
            });
            acceptor.interrupt();
        }
    }

    @Test
    void theResponseTimeoutBoundsTheWaitForHeaders() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withFixedDelay(2_000).withBody("[]")));

        Exchange exchange = transport.exchange(request(
                SERVER.baseUrl() + "/jobs",
                new FetchTimeouts(Duration.ofSeconds(1), Duration.ofMillis(300), Duration.ofSeconds(5))));

        assertThat(exchange)
                .isInstanceOfSatisfying(
                        Unanswered.class,
                        unanswered -> assertThat(unanswered.kind()).isEqualTo(FetchErrorKind.RESPONSE_TIMEOUT));
    }

    @Test
    void theTotalTimeoutBoundsABodyThatTricklesIn() {
        // The headers come at once, so only the total deadline can end this.
        SERVER.stubFor(
                get("/jobs").willReturn(aResponse().withBody("x".repeat(1_000)).withChunkedDribbleDelay(10, 3_000)));

        Exchange exchange = transport.exchange(request(
                SERVER.baseUrl() + "/jobs",
                new FetchTimeouts(Duration.ofMillis(300), Duration.ofMillis(500), Duration.ofMillis(800))));

        assertThat(exchange).isInstanceOfSatisfying(Unanswered.class, unanswered -> {
            assertThat(unanswered.kind()).isEqualTo(FetchErrorKind.TOTAL_TIMEOUT);
            assertThat(unanswered.took()).isLessThan(Duration.ofSeconds(2));
        });
    }

    @Test
    void aRefusedConnectionIsAConnectionFailure() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        Exchange exchange = transport.exchange(FetchSettings.get("http://localhost:" + closedPort + "/jobs"));

        assertThat(exchange)
                .isInstanceOfSatisfying(
                        Unanswered.class,
                        unanswered -> assertThat(unanswered.kind()).isEqualTo(FetchErrorKind.CONNECTION_FAILED));
    }

    @Test
    void identifiesItselfAsksForGzipAndSendsTheValidators() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withBody("[]")));
        FetchRequest conditional = new FetchRequest(
                HttpMethod.GET,
                URI.create(SERVER.baseUrl() + "/jobs"),
                Map.of("Accept", "application/json"),
                new byte[0],
                FetchSettings.QUICK,
                new ConditionalValidators(Optional.of("\"v1\""), Optional.of("Sun, 13 Sep 2026 12:00:00 GMT")),
                true);

        transport.exchange(conditional);

        SERVER.verify(getRequestedFor(urlEqualTo("/jobs"))
                .withHeader("User-Agent", equalTo(UserAgent.HEADER))
                .withHeader("Accept-Encoding", equalTo("gzip"))
                .withHeader("Accept", equalTo("application/json"))
                .withHeader("If-None-Match", equalTo("\"v1\""))
                .withHeader("If-Modified-Since", equalTo("Sun, 13 Sep 2026 12:00:00 GMT")));
    }

    @Test
    void aGzippedBodyIsKeptDecompressed() throws IOException {
        byte[] listing = "{\"jobs\":[{\"id\":1}]}".getBytes(UTF_8);
        SERVER.stubFor(get("/jobs")
                .willReturn(aResponse().withHeader("Content-Encoding", "gzip").withBody(gzip(listing))));

        Exchange exchange = transport.exchange(FetchSettings.get(SERVER.baseUrl() + "/jobs"));

        assertThat(exchange)
                .isInstanceOfSatisfying(
                        Answered.class, answered -> assertThat(answered.body()).isEqualTo(listing));
    }

    @Test
    void aDeclaredBodyOverTheCapIsRefusedBeforeItIsRead() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withBody("x".repeat(5_000))));

        Exchange exchange = transport.exchange(FetchSettings.get(SERVER.baseUrl() + "/jobs"));

        assertTooLarge(exchange);
    }

    @Test
    void aStreamedBodyIsCutOffAtTheCap() {
        // Chunked, so no length is declared and only counting the bytes can stop it.
        SERVER.stubFor(
                get("/jobs").willReturn(aResponse().withBody("x".repeat(20_000)).withChunkedDribbleDelay(8, 200)));

        Exchange exchange = transport.exchange(FetchSettings.get(SERVER.baseUrl() + "/jobs"));

        assertTooLarge(exchange);
    }

    @Test
    void aCompressedBombIsCutOffAtTheCapAfterDecompression() throws IOException {
        byte[] bomb = gzip(new byte[64 * 1024]);
        assertThat(bomb.length).as("the compressed body fits the cap").isLessThan(1_024);
        SERVER.stubFor(get("/jobs")
                .willReturn(aResponse().withHeader("Content-Encoding", "gzip").withBody(bomb)));

        Exchange exchange = transport.exchange(FetchSettings.get(SERVER.baseUrl() + "/jobs"));

        assertTooLarge(exchange);
    }

    @Test
    void anEncodingThatWasNotAskedForIsNotArchivedAsIfItWereTheBody() {
        SERVER.stubFor(get("/jobs")
                .willReturn(aResponse().withHeader("Content-Encoding", "br").withBody("???")));

        Exchange exchange = transport.exchange(FetchSettings.get(SERVER.baseUrl() + "/jobs"));

        assertThat(exchange)
                .isInstanceOfSatisfying(
                        Unanswered.class,
                        unanswered -> assertThat(unanswered.kind()).isEqualTo(FetchErrorKind.SERVER_ERROR));
    }

    @Test
    void theBodyOfAnErrorIsNotKept() {
        SERVER.stubFor(get("/jobs").willReturn(aResponse().withStatus(500).withBody("stack trace")));

        Exchange exchange = transport.exchange(FetchSettings.get(SERVER.baseUrl() + "/jobs"));

        assertThat(exchange).isInstanceOfSatisfying(Answered.class, answered -> {
            assertThat(answered.status()).isEqualTo(500);
            assertThat(answered.body()).isEmpty();
        });
    }

    private static void assertTooLarge(Exchange exchange) {
        assertThat(exchange).isInstanceOfSatisfying(Unanswered.class, unanswered -> {
            assertThat(unanswered.kind()).isEqualTo(FetchErrorKind.BODY_TOO_LARGE);
            assertThat(unanswered.status()).hasValue(200);
        });
    }

    private static FetchRequest request(String url, FetchTimeouts timeouts) {
        return new FetchRequest(
                HttpMethod.GET, URI.create(url), Map.of(), new byte[0], timeouts, ConditionalValidators.none(), true);
    }

    private static byte[] gzip(byte[] body) throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(compressed)) {
            out.write(body);
        }
        return compressed.toByteArray();
    }

    private static void acceptForever(ServerSocket server, List<Socket> held) {
        try {
            while (!server.isClosed()) {
                held.add(server.accept());
            }
        } catch (IOException e) {
            // The server socket was closed by the test; the held connections close with the JVM's sockets.
            held.forEach(TransportTest::closeQuietly);
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
