package dev.jobradar.radar.adapter.smartrecruiters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.List;
import org.junit.jupiter.api.Test;

class SmartRecruitersAdapterTest {

    private static final String SEARCH =
            "https://jobs.smartrecruiters.com/sr-jobs/search?limit=100&company=DeloitteRomania&keyword=Romania";
    private static final Board BOARD = Archived.board(
            "smartrecruiters:deloitteromania", SEARCH, ExtractionKind.ATS_FEED, "smartrecruiters", "DeloitteRomania");

    private final SmartRecruitersAdapter adapter = new SmartRecruitersAdapter();

    @Test
    void readsTheListingAndTakesTheDescriptionFromThePostingPage() {
        Listing listing = adapter.parse(
                BOARD,
                List.of(
                        Archived.get(SEARCH, "smartrecruiters/search.json", "application/json"),
                        Archived.get(
                                "https://jobs.smartrecruiters.com/DeloitteRomania/743999691625899",
                                "smartrecruiters/posting.html",
                                "text/html")));

        // A total below the cap of a hundred is a whole listing for its query.
        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        SeenPosting read = listing.postings().getFirst();
        PostingDraft draft = read.content().orElseThrow();
        assertThat(draft.title()).isEqualTo("Junior Audit Analyst with English - September intake");
        assertThat(draft.description().orElseThrow()).contains("Deloitte");
        assertThat(draft.country()).contains("RO");
        assertThat(read.provisional()).isFalse();
        assertThat(listing.postings().get(1).provisional()).isTrue();
    }

    @Test
    void refusesAListingLargerThanOnePageCanShow() {
        String body = "{\"offset\":0,\"limit\":100,\"totalFound\":120,\"content\":[]}";

        assertThatThrownBy(() -> adapter.parse(BOARD, List.of(Archived.getText(SEARCH, body, "application/json"))))
                .isInstanceOf(UnreadableListing.class)
                .hasMessageContaining("narrow the board's query");
    }
}
