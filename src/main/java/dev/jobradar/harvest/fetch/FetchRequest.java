package dev.jobradar.harvest.fetch;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What an adapter asks Harvesting to fetch: a request descriptor rather than a URL, so that a source queried
 * by POST is an ordinary source (ADR-0022).
 *
 * <p>{@code retryable} is declared by the source instead of being derived from the method: a POST used purely
 * as a query is safe to repeat, but only the source knows that. An empty {@code body} means there is none.
 */
public record FetchRequest(
        HttpMethod method,
        URI url,
        Map<String, String> headers,
        byte[] body,
        FetchTimeouts timeouts,
        ConditionalValidators validators,
        boolean retryable) {

    // Identification is honest and uniform (ADR-0013 §8), compression is Harvesting's because the archive holds
    // bodies decompressed (ADR-0003), conditional requests have one path through the validators, and framing
    // belongs to the transport. An adapter setting any of these would be working around Harvesting.
    private static final Set<String> HEADERS_OWNED_BY_HARVESTING =
            Set.of("user-agent", "accept-encoding", "if-none-match", "if-modified-since", "host", "content-length");

    public FetchRequest {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(headers, "headers");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(timeouts, "timeouts");
        Objects.requireNonNull(validators, "validators");
        requireAbsoluteHttp(url);
        if (body.length > 0 && !method.permitsBody()) {
            throw new IllegalArgumentException(method + " cannot carry a body: " + url);
        }
        headers = checkedCopy(headers);
        body = body.clone();
    }

    // Unmodifiable since construction already; returning it through unmodifiableMap states that where static
    // analysis can see it, because SpotBugs does not follow the assignment in the compact constructor.
    @Override
    public Map<String, String> headers() {
        return Collections.unmodifiableMap(headers);
    }

    @Override
    public byte[] body() {
        return body.clone();
    }

    // A record compares arrays by reference; two requests for the same query must be equal.
    @Override
    public boolean equals(Object other) {
        return other instanceof FetchRequest that
                && method == that.method
                && url.equals(that.url)
                && headers.equals(that.headers)
                && Arrays.equals(body, that.body)
                && timeouts.equals(that.timeouts)
                && validators.equals(that.validators)
                && retryable == that.retryable;
    }

    @Override
    public int hashCode() {
        return Objects.hash(method, url, headers, Arrays.hashCode(body), timeouts, validators, retryable);
    }

    @Override
    public String toString() {
        return "FetchRequest[" + method + " " + url + ", headers=" + headers.keySet() + ", body=" + body.length
                + " bytes, " + timeouts + ", " + validators + ", retryable=" + retryable + "]";
    }

    private static void requireAbsoluteHttp(URI url) {
        // Checked first and without echoing the address: the request is archived, credentials must not be.
        if (url.getRawUserInfo() != null) {
            throw new IllegalArgumentException("Address for host " + url.getHost() + " carries credentials");
        }
        String scheme = url.getScheme();
        boolean http = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        if (!url.isAbsolute() || !http || url.getHost() == null) {
            throw new IllegalArgumentException("Not an absolute http(s) address: " + url);
        }
    }

    private static Map<String, String> checkedCopy(Map<String, String> headers) {
        Map<String, String> copy = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        headers.forEach((name, value) -> {
            Objects.requireNonNull(name, "header name");
            Objects.requireNonNull(value, "header value");
            if (name.isBlank() || hasLineBreak(name) || hasLineBreak(value)) {
                throw new IllegalArgumentException("Malformed header: " + name.strip());
            }
            String normalised = name.toLowerCase(Locale.ROOT);
            if (HEADERS_OWNED_BY_HARVESTING.contains(normalised)) {
                throw new IllegalArgumentException(name + " is set by Harvesting, not by the request (ADR-0022)");
            }
            if (!seen.add(normalised)) {
                throw new IllegalArgumentException("Header given twice, differing only in case: " + name);
            }
            copy.put(name, value);
        });
        return Collections.unmodifiableMap(copy);
    }

    private static boolean hasLineBreak(String text) {
        return text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0;
    }
}
