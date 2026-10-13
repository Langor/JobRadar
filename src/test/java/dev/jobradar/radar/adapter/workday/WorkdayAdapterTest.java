package dev.jobradar.radar.adapter.workday;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.adapter.Withheld;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkdayAdapterTest {

    private static final String HOST = "https://worldpay.wd5.myworkdayjobs.com";
    private static final String JOBS = HOST + "/wday/cxs/worldpay/Worldpay_External_Careers_Site/jobs";
    private static final String QUERY = "{\"appliedFacets\":{},\"limit\":20,\"offset\":0,\"searchText\":\"\"}";
    private static final Board BOARD = Archived.board(
            "workday:worldpay", HOST, ExtractionKind.ATS_FEED, "workday", "worldpay/Worldpay_External_Careers_Site");

    private static final String CROWDSTRIKE = "https://crowdstrike.wd5.myworkdayjobs.com";
    private static final String CROWDSTRIKE_JOBS = CROWDSTRIKE + "/wday/cxs/crowdstrike/crowdstrikecareers/jobs";
    private static final String ROMANIA =
            "{\"appliedFacets\":{\"locationCountry\":[\"f2e609fe92974a55a05fc1cdc2852122\"]},\"limit\":20,\"offset\":0,"
                    + "\"searchText\":\"\"}";
    private static final Board CROWDSTRIKE_BOARD = Archived.board(
            "workday:crowdstrike/crowdstrikecareers",
            CROWDSTRIKE,
            ExtractionKind.ATS_FEED,
            "workday",
            "crowdstrike/crowdstrikecareers");
    private static final String CHARLOTTE_AI =
            "/job/Romania---Bucharest/Sr-Software-Engineer---Charlotte-AI--Hybrid--ROU-_R30255";
    private static final String IAM_MANAGER =
            "/job/Romania---Bucharest/Security-Engineering-Manager---Cybersecurity-IAM--Hybrid--Bucharest-_R29981";
    private static final String SHOWN = "{\"title\":\"Sr. Software Engineer - Charlotte AI (Hybrid, ROU)\","
            + "\"externalPath\":\"" + CHARLOTTE_AI + "\"}";
    private static final String HIDDEN = "{\"bulletFields\":[\"R29780\"]}";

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

    @Test
    void readsTheShownPostingsAndNamesTheHiddenOneAsWithheld() {
        Listing listing = adapter.parse(
                CROWDSTRIKE_BOARD,
                List.of(Archived.post(CROWDSTRIKE_JOBS, ROMANIA, "workday/search-hidden-posting.json")));

        // The search counts three and shows two; the third is told only by how its path would end.
        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(listing.postings()).extracting(SeenPosting::externalId).containsExactly(CHARLOTTE_AI, IAM_MANAGER);
        assertThat(listing.withheld()).containsExactly(new Withheld(List.of("_R29780")));
        assertThat(listing.withheld().getFirst().names("/job/Romania---Bucharest/Sales-Engineer_R29780"))
                .isTrue();
        assertThat(listing.withheld().getFirst().names(CHARLOTTE_AI)).isFalse();
    }

    @Test
    void offersEveryBulletFieldOfAHiddenPostingSinceTheirMeaningIsTheTenantsChoice() {
        String placed = "{\"bulletFields\":[\"R00353278\",\"Bucharest\"]}";

        Listing listing = searchedInRomania("{\"total\":2,\"jobPostings\":[" + SHOWN + "," + placed + "]}");

        assertThat(listing.withheld()).containsExactly(new Withheld(List.of("_R00353278", "_Bucharest")));
    }

    @Test
    void aHiddenPostingThatSaysNothingNamesNoPosting() {
        Listing listing = searchedInRomania("{\"total\":2,\"jobPostings\":[" + SHOWN + ",{}]}");

        assertThat(listing.withheld()).containsExactly(new Withheld(List.of()));
        assertThat(listing.withheld().getFirst().names(CHARLOTTE_AI)).isFalse();
    }

    @Test
    void aListingShortOfItsTotalEvenWithItsHiddenPostingsIsPartial() {
        Listing listing = searchedInRomania("{\"total\":5,\"jobPostings\":[" + SHOWN + "," + HIDDEN + "]}");

        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_TRUNCATED);
        assertThat(listing.postings()).extracting(SeenPosting::externalId).containsExactly(CHARLOTTE_AI);
    }

    @Test
    void namesAHiddenPostingAtTheDisplayCapToo() {
        Listing listing = searchedInRomania("{\"total\":2000,\"jobPostings\":[" + SHOWN + "," + HIDDEN + "]}");

        // A total of 2000 says nothing by counting; the hidden posting must still be told before absences count.
        assertThat(listing.withheld()).hasSize(1);
        assertThat(listing.postings()).extracting(SeenPosting::externalId).containsExactly(CHARLOTTE_AI);
    }

    @Test
    void refusesAPostingWithATitleAndNoPage() {
        String titled = "{\"title\":\"Security Engineer\",\"bulletFields\":[\"R29984\"]}";

        // Only a posting with nothing to read is hidden; any other without a page is an unknown structure.
        assertThatThrownBy(() -> searchedInRomania("{\"total\":1,\"jobPostings\":[" + titled + "]}"))
                .isInstanceOf(UnreadableListing.class)
                .hasMessageContaining("externalPath");
    }

    @Test
    void refusesASearchThatShowsOnlyHiddenPostings() {
        // Still the silent zero of ADR-0022 §4: hidden postings alone are no listing to read.
        assertThatThrownBy(() -> searchedInRomania("{\"total\":1,\"jobPostings\":[" + HIDDEN + "]}"))
                .isInstanceOf(UnreadableListing.class)
                .hasMessageContaining("shows none");
    }

    private Listing searchedInRomania(String answer) {
        return adapter.parse(CROWDSTRIKE_BOARD, List.of(Archived.postText(CROWDSTRIKE_JOBS, ROMANIA, answer)));
    }
}
