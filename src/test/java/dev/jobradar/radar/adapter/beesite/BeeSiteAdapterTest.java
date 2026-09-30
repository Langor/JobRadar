package dev.jobradar.radar.adapter.beesite;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.List;
import org.junit.jupiter.api.Test;

class BeeSiteAdapterTest {

    private static final Board BOARD = Archived.board(
            "beesite:example", "https://api-example.beesite.de/search/", ExtractionKind.ATS_FEED, "beesite", "example");

    private final BeeSiteAdapter adapter = new BeeSiteAdapter();

    @Test
    void takesTheDescriptionFromThePostingsOwnDocument() {
        String search = adapter.page(BOARD, 0).toString();
        Listing listing = adapter.parse(
                BOARD,
                List.of(
                        Archived.get(search, "beesite/search.json", "application/json"),
                        Archived.get(
                                "https://api-example.beesite.de/jobhtml/75920.json",
                                "beesite/jobhtml.json",
                                "application/json")));

        SeenPosting described = listing.postings().getFirst();
        assertThat(described.externalId()).isEqualTo("75920");
        assertThat(described.provisional()).isFalse();
        assertThat(described.content().orElseThrow().description().orElseThrow())
                .contains("Data Leakage Monitoring");
        assertThat(described.content().orElseThrow().published()).isPresent();
        // The second posting's document was not read in this attempt: it stands in by its summary.
        assertThat(listing.postings().get(1).provisional()).isTrue();
    }
}
