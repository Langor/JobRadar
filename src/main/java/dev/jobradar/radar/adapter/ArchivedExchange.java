package dev.jobradar.radar.adapter;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.fetch.HttpMethod;
import dev.jobradar.harvest.fetch.RecordedPage;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * One request an attempt made and what finally answered it, read back from the archive. A redirected request is
 * several recorded pages; this is the request as the adapter sent it, with the answer of its last hop.
 */
public class ArchivedExchange {

    private final URI requested;
    private final HttpMethod method;
    private final byte[] requestBody;
    private final RecordedPage answer;
    private final Function<RecordedPage, Body> reader;

    ArchivedExchange(
            URI requested,
            HttpMethod method,
            byte[] requestBody,
            RecordedPage answer,
            Function<RecordedPage, Body> reader) {
        this.requested = Objects.requireNonNull(requested, "requested");
        this.method = Objects.requireNonNull(method, "method");
        this.requestBody = requestBody.clone();
        this.answer = Objects.requireNonNull(answer, "answer");
        this.reader = Objects.requireNonNull(reader, "reader");
    }

    /** The address the adapter asked for, before any redirect. */
    public URI requested() {
        return requested;
    }

    public HttpMethod method() {
        return method;
    }

    public String requestBody() {
        return new String(requestBody, StandardCharsets.UTF_8);
    }

    /** The address that finally answered. */
    public URI answeredBy() {
        return answer.url();
    }

    public int status() {
        return answer.status();
    }

    public Instant receivedAt() {
        return answer.receivedAt();
    }

    /** Whether a body stands behind this answer: a success, or a 304 pointing at the previous one. */
    public boolean hasBody() {
        return answer.snapshot().isPresent();
    }

    public boolean notModified() {
        return answer.status() == 304;
    }

    public Optional<SnapshotId> snapshot() {
        return answer.snapshot();
    }

    public SnapshotId requireSnapshot() {
        return answer.snapshot()
                .orElseThrow(() -> new UnreadableListing(
                        "No body behind " + method + " " + requested + ", which answered " + answer.status()));
    }

    /** The body, decoded as its own response declared; read from the archive on first use. */
    public Body body() {
        requireSnapshot();
        return reader.apply(answer);
    }

    @Override
    public String toString() {
        return method + " " + requested + " -> " + answer.status();
    }
}
