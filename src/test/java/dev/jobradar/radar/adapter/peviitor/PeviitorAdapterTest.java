package dev.jobradar.radar.adapter.peviitor;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import java.util.List;
import org.junit.jupiter.api.Test;

class PeviitorAdapterTest {

    private static final String SEARCH = "https://api.peviitor.ro/v1/search/?q=java";
    private static final Board BOARD =
            Archived.board("peviitor:java", SEARCH, ExtractionKind.ATS_FEED, "peviitor", "java");

    @Test
    void readsAnAggregatorWithoutTakingItsScrapeDateForAPublication() {
        Listing listing = new PeviitorAdapter()
                .parse(
                        BOARD,
                        List.of(Archived.get(SEARCH + "&page=1", "peviitor/search-page-1.json", "application/json")));

        // It republishes other boards, so it is never evidence of absence (ADR-0024 §4).
        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_STRUCTURAL);
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.title()).isEqualTo("Java Developer");
        assertThat(first.employer()).contains("WESTACO SRL");
        assertThat(first.published()).isEmpty();
        assertThat(first.country()).contains("RO");
        assertThat(listing.postings().getFirst().externalId()).startsWith("https://");
    }
}
