package dev.jobradar.radar.adapter.rss;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import java.util.List;
import org.junit.jupiter.api.Test;

class RssAdapterTest {

    private static final String FEED = "https://boards.example.org/back-end.rss";
    private static final Board BOARD = Archived.board("rss:example", FEED, ExtractionKind.RSS, null, null);

    @Test
    void splitsTheEmployerFromTheTitleAndKeepsWhereARemotePostingIsOpen() {
        Listing listing =
                new RssAdapter().parse(BOARD, List.of(Archived.get(FEED, "rss/channel.xml", "application/rss+xml")));

        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_STRUCTURAL);
        PostingDraft first = listing.postings().getFirst().content().orElseThrow();
        assertThat(first.title()).isEqualTo("Senior Java Developer");
        assertThat(first.employer()).contains("Twikey");
        // The flags before each country are decoration, and are gone.
        assertThat(first.fields().get(PostingField.REMOTE_SCOPE))
                .contains("Romania")
                .doesNotContain("\uD83C");
        assertThat(first.published()).isPresent();
    }
}
