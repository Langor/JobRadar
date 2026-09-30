package dev.jobradar.radar.adapter.himalayas;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class HimalayasAdapterTest {

    private static final String SEARCH = "https://himalayas.app/jobs/api/search?q=java&country=Romania";
    private static final Board BOARD =
            Archived.board("himalayas:java-romania", SEARCH, ExtractionKind.ATS_FEED, "himalayas", "java-romania");

    @Test
    void readsRemotePostingsWithTheCountriesTheyAreOpenTo() {
        Listing listing = new HimalayasAdapter()
                .parse(
                        BOARD,
                        List.of(Archived.get(SEARCH + "&page=1", "himalayas/search-page-1.json", "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.title()).isEqualTo("Senior React Full-stack Developer");
        assertThat(first.employer()).contains("lemon.io");
        assertThat(first.fields()).containsEntry(PostingField.WORKPLACE, "remote");
        assertThat(first.fields().get(PostingField.REMOTE_SCOPE)).contains("Romania");
        // pubDate is in seconds, not milliseconds.
        assertThat(first.published().orElseThrow().at()).isEqualTo(Instant.ofEpochSecond(1790075996));
        // The link back to the posting on Himalayas that its terms ask for.
        assertThat(first.url().orElseThrow().getHost()).isEqualTo("himalayas.app");
    }
}
