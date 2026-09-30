package dev.jobradar.radar.adapter.greenhouse;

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
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class GreenhouseAdapterTest {

    private static final String LISTING = "https://boards-api.greenhouse.io/v1/boards/example/jobs?content=true";
    private static final Board BOARD = Archived.board(
            "greenhouse:example",
            "https://boards-api.greenhouse.io/v1/boards/example/jobs",
            ExtractionKind.ATS_FEED,
            "greenhouse",
            "example");

    private final GreenhouseAdapter adapter = new GreenhouseAdapter();

    @Test
    void readsTheWholeBoardWithDescriptionsAndFirstPublication() {
        Listing listing =
                adapter.parse(BOARD, List.of(Archived.get(LISTING, "greenhouse/board.json", "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(listing.postings()).hasSize(3);
        PostingDraft java = listing.postings().get(2).content().orElseThrow();
        assertThat(java.title()).isEqualTo("Senior Software Engineer - Java");
        assertThat(java.locations()).contains("Bucharest, Bucharest, Romania");
        assertThat(java.country()).contains("RO");
        assertThat(java.description())
                .hasValueSatisfying(text -> assertThat(text).doesNotContain("<"));
        // first_published, never updated_at, which moves with every edit (ADR-0016 rule 4).
        assertThat(java.published().orElseThrow().at()).isEqualTo(Instant.parse("2026-08-19T09:53:41Z"));
        assertThat(java.fields()).containsKey(PostingField.DEPARTMENT);
    }

    @Test
    void aBoardShorterThanItsTotalIsTruncated() {
        String body = "{\"jobs\":[{\"id\":1,\"title\":\"Java Developer\"}],\"meta\":{\"total\":2}}";

        Listing listing = adapter.parse(BOARD, List.of(Archived.getText(LISTING, body, "application/json")));

        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_TRUNCATED);
    }

    @Test
    void refusesAStructureItDoesNotKnow() {
        String body = "{\"positions\":[]}";

        assertThatThrownBy(() -> adapter.parse(BOARD, List.of(Archived.getText(LISTING, body, "application/json"))))
                .isInstanceOf(UnreadableListing.class);
    }
}
