package dev.jobradar.radar.adapter.luxoft;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.SeenPosting;
import java.util.List;
import org.junit.jupiter.api.Test;

class LuxoftAdapterTest {

    private static final String LISTING = "https://career.luxoft.com/jobs?country%5B%5D=Romania&perPage=60";
    private static final Board BOARD =
            Archived.board("luxoft:romania", LISTING, ExtractionKind.EMBEDDED_JSON, "luxoft", null);

    @Test
    void readsTheCardsOfEveryPageUntilOneAddsNothing() {
        Listing listing = new LuxoftAdapter()
                .parse(
                        BOARD,
                        List.of(
                                Archived.get(LISTING + "&page=1", "luxoft/listing.html", "text/html"),
                                // The second page repeats the first: the listing ends there.
                                Archived.get(LISTING + "&page=2", "luxoft/listing.html", "text/html"),
                                Archived.get(
                                        "https://career.luxoft.com/jobs/technical-architecttechnical-team-lead-28009",
                                        "luxoft/posting.html",
                                        "text/html")));

        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        // Each card appears twice on the page; each posting is read once.
        assertThat(listing.postings())
                .extracting(SeenPosting::externalId)
                .containsExactly(
                        "/jobs/technical-architecttechnical-team-lead-28009",
                        "/jobs/technical-architecttechnical-team-lead-28008");
        SeenPosting described = listing.postings().getFirst();
        assertThat(described.provisional()).isFalse();
        assertThat(described.content().orElseThrow().description()).isPresent();
        assertThat(listing.postings().get(1).provisional()).isTrue();
    }
}
