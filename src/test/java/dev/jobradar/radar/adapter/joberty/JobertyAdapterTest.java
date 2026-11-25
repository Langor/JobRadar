package dev.jobradar.radar.adapter.joberty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobertyAdapterTest {

    private static final String LISTING = "https://backend.joberty.com/api/v1/jobs?pageSize=100";
    private static final Board BOARD =
            Archived.board("joberty:jobs", LISTING, ExtractionKind.ATS_FEED, "joberty", "jobs");

    @Test
    void pagesTheWholeBoardFromZeroAndReadsEachPostingFromItsDetail() {
        JobertyAdapter adapter = new JobertyAdapter();

        assertThat(adapter.page(BOARD, 0)).isEqualTo(URI.create(LISTING + "&page=0"));
        assertThat(adapter.page(BOARD, 2)).isEqualTo(URI.create(LISTING + "&page=2"));
        assertThat(adapter.pageSize()).isEqualTo(100);
    }

    @Test
    void readsEveryPostingOfTheListingAndDescribesTheOnesWhoseDetailWasRead() {
        Listing listing = new JobertyAdapter()
                .parse(
                        BOARD,
                        List.of(
                                Archived.get(LISTING + "&page=0", "joberty/listing.json", "application/json"),
                                Archived.get(
                                        "https://backend.joberty.com/api/v1/jobs/83852",
                                        "joberty/job-83852.json",
                                        "application/json"),
                                Archived.get(
                                        "https://backend.joberty.com/api/v1/jobs/83844",
                                        "joberty/job-83844.json",
                                        "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(listing.postings()).extracting(SeenPosting::externalId).containsExactly("83844", "83852", "83654");
        // The third posting's detail was not read in this attempt: it waits as the listing summarised it.
        assertThat(listing.postings().get(2).provisional()).isTrue();

        PostingDraft java = listing.postings().get(1).content().orElseThrow();
        assertThat(java.title()).isEqualTo("Senior Software Engineer (Java)");
        assertThat(java.employer()).contains("Clarivate");
        assertThat(java.locations()).containsExactly("Belgrade (Serbia)");
        assertThat(java.country()).contains("RS");
        assertThat(java.description().orElseThrow())
                .contains("cloud-based service")
                .doesNotContain("<p>")
                .endsWith("Technologies: AWS, Java, ReactJS, Spring, TypeScript, React, Python");
        assertThat(java.url().orElseThrow())
                .isEqualTo(URI.create("https://www.joberty.com/job/clarivate/senior-software-engineer-java/83852"));
        // The board states when a posting expires, never when it was published.
        assertThat(java.published()).isEmpty();

        PostingDraft remote = listing.postings().getFirst().content().orElseThrow();
        // Where the arrangement stands in the city's place, the interpretation reads it from there.
        assertThat(remote.locations()).containsExactly("Remote (Serbia)");
        assertThat(remote.country()).contains("RS");
        assertThat(remote.fields()).containsEntry(PostingField.DEPARTMENT, "Fullstack");
    }

    @Test
    void callsAListingShortOfItsTotalTruncated() {
        String page = """
                {"totalPage":2,"totalElements":101,"items":[{"id":1,"jobTitle":"Java Developer","cities":[]}]}""";

        Listing listing = new JobertyAdapter()
                .parse(BOARD, List.of(Archived.getText(LISTING + "&page=0", page, "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_TRUNCATED);
    }

    @Test
    void refusesAListingWithoutItsTotal() {
        String page = """
                {"items":[{"id":1,"jobTitle":"Java Developer","cities":[]}]}""";

        assertThatThrownBy(() -> new JobertyAdapter()
                        .parse(BOARD, List.of(Archived.getText(LISTING + "&page=0", page, "application/json"))))
                .isInstanceOf(UnreadableListing.class);
    }
}
