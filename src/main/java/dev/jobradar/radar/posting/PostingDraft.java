package dev.jobradar.radar.posting;

import java.net.URI;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What an adapter read about one posting, before any interpretation: the posting's own words and the fields its
 * provider structures. Nothing here is normalised; that is interpretation's job and depends on versioned rules.
 *
 * @param locations the locations as the posting states them, such as {@code Bucharest, Romania}; possibly several
 * @param country the country the provider states as an ISO 3166 alpha-2 code, when it states exactly one
 * @param published the real publication date, never an update timestamp (ADR-0016 rule 4)
 * @param description the description as plain text
 * @param employer the employer the posting names; a board of many employers has no other (ADR-0024)
 */
public record PostingDraft(
        String title,
        Optional<URI> url,
        List<String> locations,
        Optional<String> country,
        Optional<Publication> published,
        Optional<String> description,
        Optional<String> employer,
        Map<PostingField, String> fields) {

    public PostingDraft {
        Objects.requireNonNull(title, "title");
        title = title.strip();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("A posting has a title");
        }
        Objects.requireNonNull(url, "url");
        locations = List.copyOf(locations.stream()
                .map(String::strip)
                .filter(location -> !location.isEmpty())
                .distinct()
                .toList());
        Objects.requireNonNull(country, "country");
        country.ifPresent(code -> {
            if (!code.matches("[A-Z]{2}")) {
                throw new IllegalArgumentException("A country is an ISO 3166 alpha-2 code, was " + code);
            }
        });
        Objects.requireNonNull(published, "published");
        description = description.map(String::strip).filter(text -> !text.isEmpty());
        employer = employer.map(String::strip).filter(name -> !name.isEmpty());
        Map<PostingField, String> kept = new EnumMap<>(PostingField.class);
        fields.forEach((field, value) -> {
            if (value != null && !value.isBlank()) {
                kept.put(field, value.strip());
            }
        });
        fields = Map.copyOf(kept);
    }

    /** A draft with only a title, for the fields to be added one by one. */
    public static PostingDraft titled(String title) {
        return new PostingDraft(
                title,
                Optional.empty(),
                List.of(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Map.of());
    }

    public PostingDraft withUrl(URI value) {
        return new PostingDraft(
                title, Optional.ofNullable(value), locations, country, published, description, employer, fields);
    }

    public PostingDraft withLocations(List<String> value) {
        return new PostingDraft(title, url, value, country, published, description, employer, fields);
    }

    public PostingDraft withCountry(String value) {
        return new PostingDraft(
                title, url, locations, Optional.ofNullable(value), published, description, employer, fields);
    }

    public PostingDraft withPublished(Publication value) {
        return new PostingDraft(
                title, url, locations, country, Optional.ofNullable(value), description, employer, fields);
    }

    /** The publication date when there is one, read from the given kind of source; unchanged otherwise. */
    public PostingDraft withPublished(Optional<Instant> at, DateSource source) {
        return at.map(instant -> withPublished(new Publication(instant, source)))
                .orElse(this);
    }

    public PostingDraft withDescription(String value) {
        return new PostingDraft(
                title, url, locations, country, published, Optional.ofNullable(value), employer, fields);
    }

    public PostingDraft withEmployer(String value) {
        return new PostingDraft(
                title, url, locations, country, published, description, Optional.ofNullable(value), fields);
    }

    public PostingDraft withField(PostingField field, String value) {
        Map<PostingField, String> more = new EnumMap<>(PostingField.class);
        more.putAll(fields);
        if (value != null) {
            more.put(field, value);
        }
        return new PostingDraft(title, url, locations, country, published, description, employer, more);
    }

    /**
     * This posting as a listing summarised it, with what its own page says added (ADR-0026). The page gives the
     * description, the date, the employer as it names itself — a board's name for it can be wrong — and its fields,
     * each over the listing's. The title stays the listing's, so the posting is still compared by what its board calls
     * it, and so do the places, unless the listing named none.
     */
    public PostingDraft describedBy(PostingDraft page) {
        Map<PostingField, String> merged = new EnumMap<>(PostingField.class);
        merged.putAll(fields);
        merged.putAll(page.fields());
        boolean placesFromPage = locations.isEmpty();
        return new PostingDraft(
                title,
                url,
                placesFromPage ? page.locations() : locations,
                placesFromPage ? page.country().or(() -> country) : country.or(page::country),
                page.published().or(() -> published),
                page.description().or(() -> description),
                page.employer().or(() -> employer),
                merged);
    }

    /** A publication date and where it was read from; an estimated one is never an adapter's to give. */
    public record Publication(Instant at, DateSource source) {

        public Publication {
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(source, "source");
        }
    }

    /** Mirrors the non-estimated values of posting_content.published_at_provenance. */
    public enum DateSource {
        PROVIDER_FIELD,
        MARKUP
    }
}
