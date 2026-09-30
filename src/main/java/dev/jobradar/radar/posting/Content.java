package dev.jobradar.radar.posting;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One content version as stored: what interpretation reads and the report shows.
 *
 * @param locations the locations as the posting stated them
 * @param fields the provider's structured fields, by the lower-case name of {@link PostingField}
 */
public record Content(
        ContentId id,
        PostingId posting,
        String title,
        Optional<String> description,
        List<String> locations,
        Optional<String> country,
        Optional<String> url,
        Optional<Instant> publishedAt,
        Optional<String> employer,
        Map<String, String> fields,
        Instant observedAt) {

    public Content {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(posting, "posting");
        Objects.requireNonNull(title, "title");
        locations = List.copyOf(locations);
        fields = Map.copyOf(fields);
        Objects.requireNonNull(observedAt, "observedAt");
    }
}
