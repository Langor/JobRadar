package dev.jobradar.radar.notify;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one class outside harvesting that reaches the network (ADR-0025): it posts a message to a chat through the
 * Telegram Bot API. The host is configuration, never data; the bot's token comes from the environment only, travels in
 * the request path the API prescribes, and is never written anywhere — not to a log, an exception or the database.
 */
@Component
public class TelegramBotApi {

    private static final Duration CONNECT = Duration.ofSeconds(10);
    // A bot token as BotFather issues it: the bot's number, a colon, and a secret of URL-safe characters. Anything
    // else is refused at start, since a malformed token would end up in the message of a failed URI.
    private static final Pattern TOKEN = Pattern.compile("\\d+:[A-Za-z0-9_-]+");
    private static final Duration ANSWER = Duration.ofSeconds(30);

    private final HttpClient client;
    private final String base;
    private final Optional<String> token;
    private final ObjectWriter json;
    private final ObjectReader answers;

    public TelegramBotApi(
            JsonMapper json,
            @Value("${jobradar.telegram.base-url:https://api.telegram.org}") String base,
            @Value("${jobradar.telegram.bot-token:}") String token) {
        this.client = HttpClient.newBuilder()
                .connectTimeout(CONNECT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.base = URI.create(base.endsWith("/") ? base : base + "/").toString();
        this.token = Optional.of(token.strip()).filter(value -> !value.isEmpty());
        if (this.token.filter(value -> !TOKEN.matcher(value).matches()).isPresent()) {
            throw new IllegalArgumentException("The bot token is not one BotFather issues: digits, a colon, a secret");
        }
        this.json = json.writer();
        this.answers = json.reader();
    }

    /** Whether a token is configured; without one nothing can be sent, and delivery says so. */
    public boolean configured() {
        return token.isPresent();
    }

    /**
     * Sends one message, HTML-formatted, to a chat.
     *
     * @param silent delivered without a sound, for a message that only says nothing is new
     * @throws DeliveryFailure when the API refuses or cannot be reached; it says when to try again if the API did
     */
    public void send(String chat, String html, boolean silent) {
        String bot = token.orElseThrow(() -> new DeliveryFailure("No bot token is configured", Optional.empty()));
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("chat_id", chat);
        message.put("text", html);
        message.put("parse_mode", "HTML");
        message.put("disable_notification", silent);
        message.put("link_preview_options", Map.of("is_disabled", true));
        // Concatenated, not resolved: the colon in the token would read as a scheme.
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "bot" + bot + "/sendMessage"))
                .timeout(ANSWER)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(message)))
                .build();
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            // The exception's own message can name the address, and the address holds the token: only its kind.
            throw new DeliveryFailure(
                    "The Bot API could not be reached: " + e.getClass().getSimpleName(), Optional.empty());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DeliveryFailure("Interrupted while sending", Optional.empty());
        }
        if (response.statusCode() / 100 == 2) {
            return;
        }
        throw refusal(response);
    }

    // The API explains a refusal in its description, and a rate limit with the seconds to wait.
    private DeliveryFailure refusal(HttpResponse<String> response) {
        String description = "";
        Optional<Duration> retryAfter = Optional.empty();
        try {
            JsonNode answer = answers.readTree(response.body());
            description = answer.path("description").asString("");
            JsonNode seconds = answer.path("parameters").path("retry_after");
            if (seconds.isNumber()) {
                retryAfter = Optional.of(Duration.ofSeconds(seconds.asLong()));
            }
        } catch (JacksonException e) {
            description = "an answer that is not JSON";
        }
        return new DeliveryFailure(
                "The Bot API refused with " + response.statusCode() + (description.isEmpty() ? "" : ": " + description),
                retryAfter);
    }

    /** A message that was not delivered; the message never contains the token. */
    public static class DeliveryFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final transient Optional<Duration> retryAfter;

        public DeliveryFailure(String message, Optional<Duration> retryAfter) {
            super(message);
            this.retryAfter = retryAfter;
        }

        /** How long the API asked to wait before the next attempt, if it asked. */
        public Optional<Duration> retryAfter() {
            return retryAfter;
        }
    }
}
