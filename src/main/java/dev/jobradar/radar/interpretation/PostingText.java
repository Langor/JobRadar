package dev.jobradar.radar.interpretation;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What interpretation reads of one content version: the posting's own words, its locations as it states them, the
 * country its provider states, the provider's structured fields by name, such as {@code workplace}, and the address
 * of its page, whose path often names its place when nothing else does.
 */
public record PostingText(
        String title,
        String description,
        List<String> locations,
        Optional<String> country,
        Map<String, String> fields,
        Optional<String> url) {

    public PostingText {
        Objects.requireNonNull(title, "title");
        description = description == null ? "" : description;
        locations = List.copyOf(locations);
        Objects.requireNonNull(country, "country");
        fields = Map.copyOf(fields);
        Objects.requireNonNull(url, "url");
    }

    /** A posting without the address of its page. */
    public PostingText(
            String title,
            String description,
            List<String> locations,
            Optional<String> country,
            Map<String, String> fields) {
        this(title, description, locations, country, fields, Optional.empty());
    }

    public Optional<String> field(String name) {
        return Optional.ofNullable(fields.get(name)).filter(value -> !value.isBlank());
    }
}
