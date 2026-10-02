package dev.jobradar.radar.adapter.remoteok;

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

class RemoteOkAdapterTest {

    private static final String LISTING = "https://remoteok.com/api";
    private static final Board BOARD =
            Archived.board("remoteok:api", LISTING, ExtractionKind.ATS_FEED, "remoteok", "api");

    @Test
    void skipsTheTermsItemAndReadsTheLatestPostings() {
        Listing listing = new RemoteOkAdapter()
                .parse(BOARD, List.of(Archived.get(LISTING, "remoteok/api.json", "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_STRUCTURAL);
        assertThat(listing.postings()).extracting(SeenPosting::externalId).containsExactly("1137434", "1137431");
        assertThat(listing.postings().getFirst().content().orElseThrow().employer())
                .isPresent();
    }

    @Test
    void repairsTextTheFeedEncodedTwice() {
        Listing listing = new RemoteOkAdapter()
                .parse(BOARD, List.of(Archived.get(LISTING, "remoteok/api-double-encoded.json", "application/json")));

        PostingDraft draft = listing.postings().getFirst().content().orElseThrow();
        assertThat(draft.title()).isEqualTo("Mecánico Automotriz Diagnóstico y Presupuestos");
        assertThat(draft.description())
                .hasValueSatisfying(text -> assertThat(text).contains("diagnóstico técnico"));
    }

    @Test
    void refusesAFeedWithoutItsTermsItem() {
        assertThatThrownBy(() -> new RemoteOkAdapter()
                        .parse(BOARD, List.of(Archived.getText(LISTING, "[{\"id\":1}]", "application/json"))))
                .isInstanceOf(UnreadableListing.class);
    }
}
