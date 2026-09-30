package dev.jobradar.radar.adapter.lever;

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
import java.util.List;
import org.junit.jupiter.api.Test;

class LeverAdapterTest {

    private static final String LISTING = "https://api.lever.co/v0/postings/example?mode=json";
    private static final Board BOARD =
            Archived.board("lever:example", LISTING, ExtractionKind.ATS_FEED, "lever", "example");

    private final LeverAdapter adapter = new LeverAdapter();

    @Test
    void assemblesTheDescriptionFromItsListsAndReadsTheWorkplace() {
        Listing listing = adapter.parse(BOARD, List.of(Archived.get(LISTING, "lever/board.json", "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(listing.postings()).hasSize(3);
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.title()).isEqualTo(".NET Developer with Angular Experience");
        assertThat(first.locations()).contains("Budapest");
        assertThat(first.fields()).containsEntry(PostingField.WORKPLACE, "hybrid");
        assertThat(first.published()).isPresent();
        assertThat(first.description().orElseThrow().length()).isGreaterThan(200);
    }

    @Test
    void refusesAnObjectWhereTheBoardIsAnArray() {
        assertThatThrownBy(() ->
                        adapter.parse(BOARD, List.of(Archived.getText(LISTING, "{\"ok\":false}", "application/json"))))
                .isInstanceOf(UnreadableListing.class);
    }
}
