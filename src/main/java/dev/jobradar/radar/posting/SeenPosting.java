package dev.jobradar.radar.posting;

import dev.jobradar.harvest.archive.SnapshotId;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One posting a listing showed, as its adapter read it from the archive. The content is absent when the listing
 * named the posting but this attempt did not read its page — its sitemap {@code lastmod} had not moved, or the
 * run's cap on posting pages was reached — so what was read before still stands (ADR-0021).
 *
 * @param externalId the provider's identifier, which with the board is the posting's identity (ADR-0004)
 * @param snapshot the response the content was read from
 * @param observedAt when that response arrived, which is when the content was true (ADR-0003)
 * @param indexLastmod the {@code lastmod} a sitemap gave for the posting's page
 * @param provisional whether the content is only the listing's summary, standing in for a posting whose own page
 *     has not been read yet: kept for a posting never recorded before, ignored for one already read, so a summary
 *     never replaces a full description
 */
public record SeenPosting(
        String externalId,
        Optional<PostingDraft> content,
        SnapshotId snapshot,
        Instant observedAt,
        Optional<Instant> indexLastmod,
        boolean provisional) {

    public SeenPosting {
        Objects.requireNonNull(externalId, "externalId");
        if (externalId.isBlank()) {
            throw new IllegalArgumentException("A posting has an identifier");
        }
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(indexLastmod, "indexLastmod");
    }

    public static SeenPosting read(String externalId, PostingDraft content, SnapshotId snapshot, Instant observedAt) {
        return new SeenPosting(externalId, Optional.of(content), snapshot, observedAt, Optional.empty(), false);
    }

    /** A posting a listing summarised and whose own page this attempt did not read. */
    public static SeenPosting provisional(
            String externalId, PostingDraft summary, SnapshotId snapshot, Instant observedAt) {
        return new SeenPosting(externalId, Optional.of(summary), snapshot, observedAt, Optional.empty(), true);
    }

    /** A posting a sitemap listed, whose page this attempt did not read. */
    public static SeenPosting listed(
            String externalId, SnapshotId snapshot, Instant observedAt, Optional<Instant> lastmod) {
        return new SeenPosting(externalId, Optional.empty(), snapshot, observedAt, lastmod, false);
    }
}
