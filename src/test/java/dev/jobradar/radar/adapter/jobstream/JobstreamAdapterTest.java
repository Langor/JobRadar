package dev.jobradar.radar.adapter.jobstream;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobstreamAdapterTest {

    private static final String SEARCH = "https://cg-jobstream-api.azurewebsites.net/api/job-search?country_code=ro-en";
    private static final Board BOARD =
            Archived.board("jobstream:ro-en", SEARCH, ExtractionKind.ATS_FEED, "jobstream", "ro-en");

    @Test
    void readsPostingsButNotAnUpdateAsTheirPublication() {
        Listing listing = new JobstreamAdapter()
                .parse(
                        BOARD,
                        List.of(Archived.get(
                                SEARCH + "&page=1&size=100", "jobstream/search-page-1.json", "application/json")));

        assertThat(listing.postings()).hasSize(2);
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.title()).isEqualTo("Data Engineer Databricks");
        assertThat(first.description()).isPresent();
        // The API states when a posting was indexed or updated, never when it was published (ADR-0016 rule 4).
        assertThat(first.published()).isEmpty();
    }
}
