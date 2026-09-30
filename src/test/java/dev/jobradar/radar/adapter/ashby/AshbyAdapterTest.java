package dev.jobradar.radar.adapter.ashby;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.List;
import org.junit.jupiter.api.Test;

class AshbyAdapterTest {

    private static final String LISTING = "https://api.ashbyhq.com/posting-api/job-board/example";
    private static final Board BOARD =
            Archived.board("ashby:example", LISTING, ExtractionKind.ATS_FEED, "ashby", "example");

    @Test
    void readsListedPostingsWithTheirWorkplaceAndEmploymentType() {
        Listing listing =
                new AshbyAdapter().parse(BOARD, List.of(Archived.get(LISTING, "ashby/board.json", "application/json")));

        assertThat(listing.postings()).hasSize(3);
        PostingDraft engineer = listing.postings().get(1).content().orElseThrow();
        assertThat(engineer.title()).isEqualTo("Software Engineer, Platform Experience");
        assertThat(engineer.fields()).containsKeys(PostingField.WORKPLACE, PostingField.EMPLOYMENT_TYPE);
        assertThat(engineer.published()).isPresent();
        assertThat(engineer.description()).isPresent();
    }

    @Test
    void leavesOutAPostingTheEmployerKeepsUnlisted() {
        String body = """
                {"jobs":[{"id":"a","title":"Listed","isListed":true},{"id":"b","title":"Hidden","isListed":false}]}""";

        Listing listing = new AshbyAdapter().parse(BOARD, List.of(Archived.getText(LISTING, body, "application/json")));

        assertThat(listing.postings()).extracting(SeenPosting::externalId).containsExactly("a");
    }
}
