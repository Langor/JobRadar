package dev.jobradar.harvest.fetch;

import dev.jobradar.harvest.archive.SnapshotId;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.util.InvalidMimeTypeException;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

/**
 * One exchange of an attempt as the archive recorded it: the request that was sent and what answered, with a
 * reference to the body when there was one. A redirect is a page of its own, so a request that was redirected is
 * several pages in a row, the last of which carries the answer; a redirect that was not followed is the last page of
 * its request.
 *
 * <p>The page's own headers are the ones to decode its body with: a snapshot shared by two responses keeps the
 * content type of the first (ADR-0003).
 *
 * @param headers response headers, names in lower case
 */
public record RecordedPage(
        int pageNo,
        URI url,
        HttpMethod method,
        byte[] requestBody,
        int status,
        Map<String, List<String>> headers,
        Instant receivedAt,
        Optional<SnapshotId> snapshot) {

    public RecordedPage {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(receivedAt, "receivedAt");
        Objects.requireNonNull(snapshot, "snapshot");
        requestBody = requestBody.clone();
        headers = Map.copyOf(headers);
    }

    @Override
    public byte[] requestBody() {
        return requestBody.clone();
    }

    public boolean isRedirect() {
        return status / 100 == 3 && status != 304;
    }

    /**
     * Whether the page recorded next is this redirect's next hop: a GET of the address its {@code Location} names. A
     * redirect that was not followed — its target refused, disallowed or one hop too many — is the last page of its
     * request, and the page after it belongs to another.
     */
    public boolean leadsTo(RecordedPage next) {
        return isRedirect()
                && next.method() == HttpMethod.GET
                && header("location")
                        .flatMap(location -> RedirectTarget.of(url, location))
                        .filter(next.url()::equals)
                        .isPresent();
    }

    public Optional<String> header(String name) {
        List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    /** The media type this response declared, such as {@code application/json}, in lower case. */
    public Optional<String> mediaType() {
        return mimeType().map(type -> (type.getType() + "/" + type.getSubtype()).toLowerCase(Locale.ROOT));
    }

    /** The charset this response declared, when it declared one Java knows. */
    public Optional<Charset> charset() {
        return mimeType().map(type -> type.getParameter("charset")).flatMap(RecordedPage::knownCharset);
    }

    private Optional<MimeType> mimeType() {
        try {
            return header("content-type").map(MimeTypeUtils::parseMimeType);
        } catch (InvalidMimeTypeException e) {
            return Optional.empty();
        }
    }

    private static Optional<Charset> knownCharset(String name) {
        try {
            return Optional.of(Charset.forName(name.strip().replace("\"", "")));
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            return Optional.empty();
        }
    }
}
