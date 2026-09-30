package dev.jobradar.radar.adapter.teamtailor;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import java.util.List;
import org.junit.jupiter.api.Test;

class TeamtailorAdapterTest {

    private static final String LISTING = "https://example.teamtailor.com/jobs.json";
    private static final Board BOARD =
            Archived.board("teamtailor:example", LISTING, ExtractionKind.ATS_FEED, "teamtailor", "example");

    @Test
    void readsTheEmbeddedMarkupAndIsNeverEvidenceOfAbsence() {
        Listing listing = new TeamtailorAdapter()
                .parse(BOARD, List.of(Archived.get(LISTING, "teamtailor/jobs.json", "application/json")));

        // The feed is the top of the board only (ADR-0005 rule 2).
        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_STRUCTURAL);
        assertThat(listing.postings()).hasSize(2);
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.title()).isEqualTo("Java Cloud & DevOps Engineer (ReadID)");
        assertThat(first.published()).isPresent();
        assertThat(first.description()).isPresent();
    }
}
