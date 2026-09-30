package dev.jobradar.radar.adapter.personio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.util.List;
import org.junit.jupiter.api.Test;

class PersonioAdapterTest {

    private static final String LISTING = "https://example.jobs.personio.de/xml?language=en";
    private static final Board BOARD = Archived.board(
            "personio:example", "https://example.jobs.personio.de/xml", ExtractionKind.ATS_FEED, "personio", "example");

    @Test
    void readsPositionsWithTheSubsidiaryAsEmployer() {
        Listing listing = new PersonioAdapter()
                .parse(BOARD, List.of(Archived.get(LISTING, "personio/board.xml", "application/xml")));

        assertThat(listing.postings()).hasSize(2);
        assertThat(listing.postings().getFirst().externalId()).isEqualTo("2672935");
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.title()).isEqualTo("Account Executive – New Business");
        assertThat(first.employer()).contains("Matrix42 Denmark ApS");
        assertThat(first.fields()).containsEntry(PostingField.EMPLOYMENT_TYPE, "permanent");
        assertThat(first.description().orElseThrow()).contains("Your mission");
    }

    @Test
    void refusesAnythingButItsFeed() {
        assertThatThrownBy(() -> new PersonioAdapter()
                        .parse(BOARD, List.of(Archived.getText(LISTING, "<html></html>", "text/html"))))
                .isInstanceOf(UnreadableListing.class);
    }
}
