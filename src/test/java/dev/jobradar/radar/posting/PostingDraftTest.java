package dev.jobradar.radar.posting;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PostingDraftTest {

    private static final URI LINK = URI.create("https://careers.employer.example.org/jobs/42");

    @Test
    void addsWhatItsOwnPageSaysToWhatAListingSummarised() {
        PostingDraft listed = PostingDraft.titled("Java Developer - Full Remote")
                .withUrl(LINK)
                .withLocations(List.of("Bucuresti"))
                .withEmployer("DEUTSCHE BAHN CARGO")
                .withField(PostingField.WORKPLACE, "on-site");
        PostingDraft page = PostingDraft.titled("Java Developer (Remote)")
                .withUrl(URI.create("https://careers.employer.example.org/en/jobs/42"))
                .withLocations(List.of("Bucharest, Romania"))
                .withCountry("RO")
                .withDescription("Java, Spring and Kafka.")
                .withEmployer("Deutsche Bank")
                .withPublished(new PostingDraft.Publication(
                        Instant.parse("2026-09-29T00:00:00Z"), PostingDraft.DateSource.MARKUP))
                .withField(PostingField.WORKPLACE, "remote")
                .withField(PostingField.IDENTIFIER, "R0114189");

        PostingDraft described = listed.describedBy(page);

        // The board's title and places stay, so the posting is compared as its board names it; the rest is the page's.
        assertThat(described.title()).isEqualTo("Java Developer - Full Remote");
        assertThat(described.url()).contains(LINK);
        assertThat(described.locations()).containsExactly("Bucuresti");
        assertThat(described.country()).contains("RO");
        assertThat(described.description()).contains("Java, Spring and Kafka.");
        assertThat(described.employer())
                .as("a board's name for an employer can be wrong")
                .contains("Deutsche Bank");
        assertThat(described.published()).isEqualTo(page.published());
        assertThat(described.fields())
                .isEqualTo(Map.of(PostingField.WORKPLACE, "remote", PostingField.IDENTIFIER, "R0114189"));
    }

    @Test
    void takesThePagesPlacesWhenTheListingNamedNone() {
        PostingDraft listed = PostingDraft.titled("Java Developer").withEmployer("Example");
        PostingDraft page = PostingDraft.titled("Java Developer")
                .withLocations(List.of("Cluj-Napoca"))
                .withCountry("RO");

        PostingDraft described = listed.describedBy(page);

        assertThat(described.locations()).containsExactly("Cluj-Napoca");
        assertThat(described.country()).contains("RO");
        assertThat(described.employer())
                .as("a page without an employer leaves the listing's")
                .contains("Example");
        assertThat(described.description()).isEmpty();
    }
}
