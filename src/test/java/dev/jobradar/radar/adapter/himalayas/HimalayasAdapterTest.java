package dev.jobradar.radar.adapter.himalayas;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class HimalayasAdapterTest {

    private static final String SEARCH = "https://himalayas.app/jobs/api/search?q=java&country=Romania";
    private static final Board BOARD =
            Archived.board("himalayas:java-romania", SEARCH, ExtractionKind.ATS_FEED, "himalayas", "java-romania");

    @Test
    void asksForTheFirstPageOnlyTheNewestFirstAndWithoutThePageItsRobotsTxtCloses() {
        HimalayasAdapter adapter = new HimalayasAdapter();

        // robots.txt: Disallow /jobs*&page= and /jobs/*?page=, which is every page of the search.
        assertThat(adapter.page(BOARD, 0)).isEqualTo(URI.create(SEARCH + "&sort=recent"));
        assertThat(adapter.page(BOARD, 0).toString()).doesNotContain("page=");
        assertThat(adapter.pagesReadable()).isEqualTo(1);
        Board sorted = Archived.board(
                "himalayas:java-romania", SEARCH + "&sort=relevant", ExtractionKind.ATS_FEED, "himalayas", "x");
        assertThat(adapter.page(sorted, 0))
                .as("an order the board states is kept")
                .isEqualTo(URI.create(SEARCH + "&sort=relevant"));
    }

    @Test
    void callsTheFirstPageOfALargerSearchAPartByTheSourcesRule() {
        String page = new String(Archived.fixture("himalayas/search-page-1.json"), StandardCharsets.UTF_8)
                .replace("\"totalCount\": 2", "\"totalCount\": 253")
                .replace("\"totalCount\":2", "\"totalCount\":253");

        Listing listing = new HimalayasAdapter()
                .parse(BOARD, List.of(Archived.getText(SEARCH + "&sort=recent", page, "application/json")));

        // Not truncated: nothing failed, and the rest of the board may not be asked for.
        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_STRUCTURAL);
        assertThat(listing.postings()).hasSize(2);
    }

    @Test
    void readsRemotePostingsWithTheCountriesTheyAreOpenTo() {
        // An attempt archived before 19 October, when each page was asked for with page=N.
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
