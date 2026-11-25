package dev.jobradar.radar.adapter.helloworld;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.run.Completeness;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.adapter.ArchivedExchange;
import dev.jobradar.radar.adapter.Listing;
import dev.jobradar.radar.adapter.UnreadableListing;
import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.posting.PostingDraft;
import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.posting.SeenPosting;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class HelloWorldAdapterTest {

    private static final String LISTING = "https://www.helloworld.rs/oglasi-za-posao?workplace%5B%5D=remote";
    private static final String SECOND_PAGE =
            "https://www.helloworld.rs/oglasi-za-posao/stranica/30?workplace%5B%5D=remote";
    private static final String IN_SERBIA = "https://www.helloworld.rs/posao/Fullstack-Developer/Proximus-d.o.o/766944";
    private static final String ABROAD =
            "https://www.helloworld.rs/posao/Software-Engineer-Interfaces-Backend/Supabase/768508";
    private static final Board BOARD =
            Archived.board("helloworld:remote", LISTING, ExtractionKind.CSS, "helloworld", null);

    private static final ArchivedExchange FIRST =
            Archived.get(LISTING, "helloworld/listing-first-page.html", "text/html");
    private static final ArchivedExchange SECOND =
            Archived.get(SECOND_PAGE, "helloworld/listing-second-page.html", "text/html");

    @Test
    void readsThePagesUntilTheNumberTheHeadingStates() {
        Listing listing = new HelloWorldAdapter().parse(BOARD, List.of(FIRST, SECOND));

        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(listing.postings())
                .extracting(SeenPosting::externalId)
                .containsExactly("766944", "767880", "768508");
        // No posting page was read in this attempt: each waits as its card summarised it.
        assertThat(listing.postings()).allMatch(SeenPosting::provisional);
        PostingDraft card = listing.postings().get(1).content().orElseThrow();
        assertThat(card.title()).isEqualTo("Developer Relations Engineer");
        assertThat(card.employer()).contains("Supabase");
        assertThat(card.url().orElseThrow())
                .isEqualTo(URI.create("https://www.helloworld.rs/posao/Developer-Relations-Engineer/Supabase/767880"));
    }

    @Test
    void staysTruncatedWhenAPageIsMissing() {
        Listing listing = new HelloWorldAdapter().parse(BOARD, List.of(FIRST));

        assertThat(listing.completeness()).isEqualTo(Completeness.PARTIAL_TRUNCATED);
        assertThat(listing.postings()).hasSize(2);
    }

    @Test
    void readsTheTextOfThePageInPlaceOfTheSentenceInItsMarkup() {
        Listing listing = new HelloWorldAdapter()
                .parse(
                        BOARD,
                        List.of(
                                FIRST,
                                SECOND,
                                Archived.get(IN_SERBIA, "helloworld/posting-in-serbia.html", "text/html"),
                                Archived.get(ABROAD, "helloworld/posting-abroad.html", "text/html")));

        PostingDraft inSerbia = listing.postings().getFirst().content().orElseThrow();
        assertThat(listing.postings().getFirst().provisional()).isFalse();
        assertThat(inSerbia.description().orElseThrow())
                .startsWith("We are Team Possible!")
                .doesNotContain("raspisuje oglas");
        assertThat(inSerbia.published().orElseThrow().at()).isEqualTo(Instant.parse("2026-11-13T00:00:00Z"));
        assertThat(inSerbia.url().orElseThrow()).isEqualTo(URI.create(IN_SERBIA));
    }

    @Test
    void takesARemoteCardOfTheSerbianMarketAsOpenToSerbiaAndOneFromAbroadAsOpenToAnyone() {
        Listing listing = new HelloWorldAdapter()
                .parse(
                        BOARD,
                        List.of(
                                FIRST,
                                SECOND,
                                Archived.get(IN_SERBIA, "helloworld/posting-in-serbia.html", "text/html"),
                                Archived.get(ABROAD, "helloworld/posting-abroad.html", "text/html")));

        PostingDraft inSerbia = listing.postings().getFirst().content().orElseThrow();
        assertThat(inSerbia.locations()).containsExactly("Rad od kuće");
        assertThat(inSerbia.country()).contains("RS");
        assertThat(inSerbia.fields())
                .containsEntry(PostingField.WORKPLACE, "remote")
                .containsEntry(PostingField.REMOTE_SCOPE, "Serbia");

        PostingDraft abroad = listing.postings().get(2).content().orElseThrow();
        assertThat(abroad.title()).isEqualTo("Software Engineer - Interfaces Backend");
        assertThat(abroad.locations()).containsExactly("Inostranstvo, Inostranstvo | Rad od kuće");
        assertThat(abroad.country()).isEmpty();
        assertThat(abroad.fields())
                .containsEntry(PostingField.WORKPLACE, "remote")
                .containsEntry(PostingField.REMOTE_SCOPE, "Worldwide");
    }

    @Test
    void refusesAListingPageWithoutTheNumberOfItsPostings() {
        String page = "<html><body><h3><a data-job-id=\"1\" href=\"/posao/Java/Firma/1\">Java</a></h3></body></html>";

        assertThatThrownBy(() ->
                        new HelloWorldAdapter().parse(BOARD, List.of(Archived.getText(LISTING, page, "text/html"))))
                .isInstanceOf(UnreadableListing.class);
    }
}
