package dev.jobradar.radar.adapter.workday;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkdayAdapterTest {

    private static final String HOST = "https://worldpay.wd5.myworkdayjobs.com";
    private static final String JOBS = HOST + "/wday/cxs/worldpay/Worldpay_External_Careers_Site/jobs";
    private static final String QUERY = "{\"appliedFacets\":{},\"limit\":20,\"offset\":0,\"searchText\":\"\"}";
    private static final Board BOARD = Archived.board(
            "workday:worldpay", HOST, ExtractionKind.ATS_FEED, "workday", "worldpay/Worldpay_External_Careers_Site");

    private final WorkdayAdapter adapter = new WorkdayAdapter();

    @Test
    void readsTheSearchAndEnrichesAPostingFromItsDetail() {
        String path = "/job/GATESHEAD--UNITED-KINGDOM/Regional-Business-Manager---North-East-England_JR0611326";

        Listing listing = adapter.parse(
                BOARD,
                List.of(
                        Archived.post(JOBS, QUERY, "workday/search.json"),
                        Archived.get(
                                HOST + "/wday/cxs/worldpay/Worldpay_External_Careers_Site" + path,
                                "workday/detail.json",
                                "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(listing.postings()).hasSize(2);
        PostingDraft detailed = listing.postings().getFirst().content().orElseThrow();
        assertThat(detailed.description()).isPresent();
        assertThat(detailed.published()).isPresent();
        assertThat(detailed.country()).isPresent();
        assertThat(listing.postings().get(1).provisional()).isTrue();
    }

    @Test
    void refusesASearchThatStatesPostingsAndShowsNone() {
        String empty = "{\"total\":5,\"jobPostings\":[],\"facets\":[]}";

        // The silent zero of ADR-0022 §4: a valid structure with nothing in it is not an empty board.
        assertThatThrownBy(() -> adapter.parse(BOARD, List.of(Archived.postText(JOBS, QUERY, empty))))
                .isInstanceOf(UnreadableListing.class);
    }
}
