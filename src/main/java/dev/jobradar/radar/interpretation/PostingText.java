package dev.jobradar.radar.interpretation;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What interpretation reads of one content version: the posting's own words, its locations as it states them, the
 * country its provider states, the provider's structured fields by name, such as {@code workplace}, and the address
 * of its page, whose path often names its place when nothing else does.
 *
 * @param ofManyEmployers whether its board is a board of many employers, whose fields can be the board's defaults
 */
public record PostingText(
        String title,
        String description,
        List<String> locations,
        Optional<String> country,
        Map<String, String> fields,
        Optional<String> url,
        boolean ofManyEmployers) {

    public PostingText {
        Objects.requireNonNull(title, "title");
        description = description == null ? "" : description;
        locations = List.copyOf(locations);
        Objects.requireNonNull(country, "country");
        fields = Map.copyOf(fields);
        Objects.requireNonNull(url, "url");
    }

    /** A posting of an employer's own board. */
    public PostingText(
            String title,
            String description,
            List<String> locations,
            Optional<String> country,
            Map<String, String> fields,
            Optional<String> url) {
        this(title, description, locations, country, fields, url, false);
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
