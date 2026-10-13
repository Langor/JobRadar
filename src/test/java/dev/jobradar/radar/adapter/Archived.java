package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.fetch.HttpMethod;
import dev.jobradar.harvest.fetch.RecordedPage;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.BoardId;
import dev.jobradar.radar.company.ExtractionKind;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Exchanges as the archive would give them back, built from recorded fixtures: adapters are tested with no HTTP at
 * all, which is what parsing from the archive makes possible (ADR-0012).
 */
public final class Archived {

    public static final Instant RECEIVED = Instant.parse("2026-09-30T12:00:00Z");
    private static final AtomicLong SNAPSHOTS = new AtomicLong();

    private Archived() {}

    /** A GET that answered 200 with the fixture at this path under src/test/resources/fixtures. */
    public static ArchivedExchange get(String url, String fixture, String contentType) {
        return answered(url, HttpMethod.GET, "", fixture(fixture), contentType, 200);
    }

    public static ArchivedExchange post(String url, String body, String fixture) {
        return answered(url, HttpMethod.POST, body, fixture(fixture), "application/json", 200);
    }

    /** A GET that answered with these exact bytes. */
    public static ArchivedExchange bytes(String url, byte[] body, String contentType) {
        return answered(url, HttpMethod.GET, "", body, contentType, 200);
    }

    /** A POST that answered with a body given here rather than a fixture. */
    public static ArchivedExchange postText(String url, String requestBody, String body) {
        return answered(
                url, HttpMethod.POST, requestBody, body.getBytes(StandardCharsets.UTF_8), "application/json", 200);
    }

    /** A GET that answered with a body given here rather than a fixture: for a structure the adapter must refuse. */
    public static ArchivedExchange getText(String url, String body, String contentType) {
        return answered(url, HttpMethod.GET, "", body.getBytes(StandardCharsets.UTF_8), contentType, 200);
    }

    /** A GET sent on by a redirect, answered 200 at another address with a body given here. */
    public static ArchivedExchange redirected(String url, String answeredBy, String body) {
        URI address = URI.create(answeredBy);
        RecordedPage page = new RecordedPage(
                1,
                address,
                HttpMethod.GET,
                new byte[0],
                200,
                Map.of("content-type", List.of("text/html; charset=utf-8")),
                RECEIVED,
                Optional.of(new SnapshotId(SNAPSHOTS.incrementAndGet())));
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return new ArchivedExchange(
                URI.create(url),
                HttpMethod.GET,
                new byte[0],
                page,
                answered -> new Body(bytes, answered.charset(), address));
    }

    public static ArchivedExchange notFound(String url) {
        return answered(url, 404);
    }

    /** A GET that answered with this status and no body to keep. */
    public static ArchivedExchange answered(String url, int status) {
        RecordedPage page = new RecordedPage(
                0, URI.create(url), HttpMethod.GET, new byte[0], status, Map.of(), RECEIVED, Optional.empty());
        return new ArchivedExchange(URI.create(url), HttpMethod.GET, new byte[0], page, answered -> {
            throw new IllegalStateException("No body behind a " + status);
        });
    }

    public static Board board(String key, String address, ExtractionKind kind, String provider, String slug) {
        return board(key, address, kind, provider, slug, List.of());
    }

    /** A sitemap board whose owner declared that addresses under these paths are not posting pages. */
    public static Board board(
            String key, String address, ExtractionKind kind, String provider, String slug, List<String> excluded) {
        return new Board(
                new BoardId(1),
                new SourceId(1),
                key,
                URI.create(address),
                kind,
                Optional.ofNullable(provider),
                Optional.ofNullable(slug),
                true,
                Optional.of("Example"),
                excluded);
    }

    public static byte[] fixture(String path) {
        try (InputStream in = Archived.class.getResourceAsStream("/fixtures/" + path)) {
            if (in == null) {
                throw new IllegalArgumentException("No fixture " + path);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ArchivedExchange answered(
            String url, HttpMethod method, String requestBody, byte[] body, String contentType, int status) {
        URI address = URI.create(url);
        byte[] request = requestBody.getBytes(StandardCharsets.UTF_8);
        RecordedPage page = new RecordedPage(
                0,
                address,
                method,
                request,
                status,
                Map.of("content-type", List.of(contentType)),
                RECEIVED,
                Optional.of(new SnapshotId(SNAPSHOTS.incrementAndGet())));
        return new ArchivedExchange(
                address, method, request, page, answered -> new Body(body, answered.charset(), address));
    }
}
