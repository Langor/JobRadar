package dev.jobradar.radar.adapter;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * An archived response body, decoded the way its own response declared. A sitemap served as a {@code .gz} file is
 * compressed by the site, not by the transport, so its bytes arrive in the archive still compressed and are opened
 * here (ADR-0021 addendum).
 */
public class Body {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int GZIP_MAGIC_FIRST = 0x1f;
    private static final int GZIP_MAGIC_SECOND = 0x8b;
    private static final int MAX_EXPANDED = 64 * 1024 * 1024;

    private final byte[] bytes;
    private final Optional<Charset> charset;
    private final URI address;

    public Body(byte[] bytes, Optional<Charset> charset, URI address) {
        this.bytes = unzipped(Objects.requireNonNull(bytes, "bytes"));
        this.charset = Objects.requireNonNull(charset, "charset");
        this.address = Objects.requireNonNull(address, "address");
    }

    /** The address the body was read from, which relative links in it resolve against. */
    public URI address() {
        return address;
    }

    public int size() {
        return bytes.length;
    }

    /** The body as text: in its declared charset, or UTF-8, which JSON and XML default to. */
    public String text() {
        String text = new String(bytes, charset.orElse(StandardCharsets.UTF_8));
        return text.startsWith("﻿") ? text.substring(1) : text;
    }

    public JsonNode json() {
        try {
            return JSON.readTree(text());
        } catch (JacksonException e) {
            throw new UnreadableListing(
                    "Expected JSON from " + address + ", got " + describe() + ": " + e.getOriginalMessage(), e);
        }
    }

    /** The body as an HTML document; jsoup finds the charset in the markup when the response did not declare one. */
    public Document html() {
        if (charset.isPresent()) {
            return Jsoup.parse(text(), address.toString());
        }
        try {
            return Jsoup.parse(new ByteArrayInputStream(bytes), null, address.toString());
        } catch (IOException e) {
            throw new UnreadableListing("Cannot read the HTML of " + address, e);
        }
    }

    public InputStream stream() {
        return new ByteArrayInputStream(bytes);
    }

    /** The first characters of the body, for an error message that shows what arrived instead. */
    public String describe() {
        String text = text().strip().replaceAll("\\s+", " ");
        return bytes.length + " bytes starting \"" + (text.length() > 120 ? text.substring(0, 120) + "…" : text) + "\"";
    }

    private static byte[] unzipped(byte[] bytes) {
        if (bytes.length < 2 || (bytes[0] & 0xff) != GZIP_MAGIC_FIRST || (bytes[1] & 0xff) != GZIP_MAGIC_SECOND) {
            return bytes.clone();
        }
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            // The transport caps what it receives; what a body expands to here needs a cap of its own.
            byte[] expanded = in.readNBytes(MAX_EXPANDED + 1);
            if (expanded.length > MAX_EXPANDED) {
                throw new UnreadableListing("A gzip body expands past " + MAX_EXPANDED + " bytes");
            }
            return expanded;
        } catch (IOException e) {
            throw new UnreadableListing("A gzip body that does not decompress: " + e.getMessage(), e);
        }
    }
}
