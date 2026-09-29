package dev.jobradar.harvest.archive;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * An archived body exactly as received, after transport decompression and before any decoding to text
 * (ADR-0003), with what the response declared about it. Decoding is the reader's business.
 */
public record StoredSnapshot(
        SnapshotId id, byte[] body, Optional<String> contentType, Optional<String> declaredCharset) {

    public StoredSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(declaredCharset, "declaredCharset");
        body = body.clone();
    }

    @Override
    public byte[] body() {
        return body.clone();
    }

    // A record compares arrays by reference; two reads of one snapshot must be equal.
    @Override
    public boolean equals(Object other) {
        return other instanceof StoredSnapshot that
                && id.equals(that.id)
                && Arrays.equals(body, that.body)
                && contentType.equals(that.contentType)
                && declaredCharset.equals(that.declaredCharset);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, Arrays.hashCode(body), contentType, declaredCharset);
    }

    @Override
    public String toString() {
        return "StoredSnapshot[" + id + ", " + body.length + " bytes, " + contentType + ", " + declaredCharset + "]";
    }
}
