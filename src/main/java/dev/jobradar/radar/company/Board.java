package dev.jobradar.radar.company;

import dev.jobradar.harvest.source.SourceId;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A board as an adapter and a report need it: how its listing is read and where, and whose it is. A board of many
 * employers has no company (ADR-0024).
 *
 * @param key the key of its harvest source, such as {@code sitemap:careers.example.org}
 * @param address the source's base address, which the adapter builds its requests from
 * @param company the display name of its company, when it has one
 * @param excludedPaths the path prefixes under which a sitemap's addresses are not posting pages, as the owner
 *     declared them; a filter by address may only exclude (invariant 5)
 */
public record Board(
        BoardId id,
        SourceId source,
        String key,
        URI address,
        ExtractionKind kind,
        Optional<String> provider,
        Optional<String> slug,
        boolean declaresComplete,
        Optional<String> company,
        List<String> excludedPaths) {

    public Board {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(slug, "slug");
        Objects.requireNonNull(company, "company");
        excludedPaths = List.copyOf(excludedPaths);
    }

    /** Whether the owner declared that addresses under this path are not posting pages. */
    public boolean excludes(String rawPath) {
        return excludedPaths.stream().anyMatch(rawPath::startsWith);
    }

    /** The slug, which a board read through a provider always has (board_feed_names_its_provider). */
    public String requireSlug() {
        return slug.orElseThrow(() -> new IllegalStateException("Board " + key + " has no slug"));
    }
}
