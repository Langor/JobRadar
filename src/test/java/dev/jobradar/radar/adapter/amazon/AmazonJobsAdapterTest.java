package dev.jobradar.radar.adapter.amazon;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AmazonJobsAdapterTest {

    private static final String SEARCH =
            "https://www.amazon.jobs/en/search.json?normalized_country_code%5B%5D=ROU" + "&result_limit=100";
    private static final Board BOARD =
            Archived.board("amazon-jobs:rou", SEARCH, ExtractionKind.ATS_FEED, "amazon-jobs", "ROU");

    @Test
    void readsQualificationsIntoTheDescriptionAndAWrittenOutDate() {
        Listing listing = new AmazonJobsAdapter()
                .parse(
                        BOARD,
                        List.of(Archived.get(SEARCH + "&offset=0", "amazon-jobs/search.json", "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(listing.postings().getFirst().externalId()).isEqualTo("10557565");
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.country()).contains("RO");
        assertThat(first.description().orElseThrow()).contains("Basic qualifications");
        assertThat(first.published().orElseThrow().at()).isEqualTo(Instant.parse("2026-09-23T00:00:00Z"));
        assertThat(first.url().orElseThrow().toString()).startsWith("https://www.amazon.jobs/en/jobs/10557565");
    }
}
