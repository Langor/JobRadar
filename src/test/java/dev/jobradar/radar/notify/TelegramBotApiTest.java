package dev.jobradar.radar.notify;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** The delivery client against WireMock on the loopback interface: tests never reach the Bot API (ADR-0025). */
class TelegramBotApiTest {

    private static final String TOKEN = "123456:test-token-not-real";

    @RegisterExtension
    static final WireMockExtension API = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().gzipDisabled(true))
            .build();

    private TelegramBotApi api(String token) {
        return new TelegramBotApi(JsonMapper.builder().build(), API.baseUrl(), token);
    }

    @Test
    void postsTheMessageAsHtmlToTheChat() {
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendMessage")).willReturn(okJson("{\"ok\":true}")));

        api(TOKEN).send("42", "<b>JobRadar</b> · run 7", true);

        API.verify(postRequestedFor(urlEqualTo("/bot" + TOKEN + "/sendMessage")).withRequestBody(equalToJson("""
                        {"chat_id": "42", "text": "<b>JobRadar</b> · run 7", "parse_mode": "HTML",
                         "disable_notification": true, "link_preview_options": {"is_disabled": true}}""")));
    }

    @Test
    void sendsAFileAsADocumentToTheChat(@TempDir Path directory) throws IOException {
        Path report = Files.writeString(directory.resolve("2026-10-05-1400-run-8.html"), "<p>Bucureşti</p>");
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendDocument")).willReturn(okJson("{\"ok\":true}")));

        api(TOKEN).sendDocument("42", report, true);

        API.verify(postRequestedFor(urlEqualTo("/bot" + TOKEN + "/sendDocument"))
                .withHeader("Content-Type", matching("multipart/form-data; boundary=jobradar-.+"))
                .withRequestBody(containing("name=\"chat_id\"\r\n\r\n42\r\n"))
                .withRequestBody(containing("name=\"disable_notification\"\r\n\r\ntrue\r\n"))
                .withRequestBody(containing("name=\"document\"; filename=\"2026-10-05-1400-run-8.html\"\r\n"
                        + "Content-Type: text/html; charset=utf-8\r\n\r\n<p>Bucureşti</p>\r\n")));
    }

    @Test
    void saysHowLongTheApiAskedToWait() {
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendMessage"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"ok": false, "error_code": 429, "description": "Too Many Requests: retry after 31",
                                 "parameters": {"retry_after": 31}}""")));

        assertThatThrownBy(() -> api(TOKEN).send("42", "text", false))
                .isInstanceOfSatisfying(TelegramBotApi.DeliveryFailure.class, failure -> {
                    assertThat(failure.retryAfter()).contains(Duration.ofSeconds(31));
                    assertThat(failure.getMessage()).contains("429", "Too Many Requests");
                });
    }

    @Test
    void neverPutsTheTokenInWhatItReports() {
        API.stubFor(post(urlEqualTo("/bot" + TOKEN + "/sendMessage"))
                .willReturn(
                        aResponse().withStatus(400).withBody("{\"ok\": false, \"description\": \"chat not found\"}")));
        TelegramBotApi unreachable = new TelegramBotApi(JsonMapper.builder().build(), "http://127.0.0.1:1", TOKEN);

        assertThatThrownBy(() -> api(TOKEN).send("42", "text", false))
                .hasMessageContaining("chat not found")
                .hasMessageNotContaining(TOKEN);
        assertThatThrownBy(() -> unreachable.send("42", "text", false))
                .isInstanceOf(TelegramBotApi.DeliveryFailure.class)
                .hasMessageNotContaining(TOKEN)
                .hasNoCause();
    }

    @Test
    void sendsNothingWithoutAToken() {
        TelegramBotApi unconfigured = api("  ");

        assertThat(unconfigured.configured()).isFalse();
        assertThatThrownBy(() -> unconfigured.send("42", "text", false))
                .isInstanceOf(TelegramBotApi.DeliveryFailure.class)
                .hasMessageContaining("No bot token");
        assertThat(API.getAllServeEvents()).isEmpty();
    }
}
