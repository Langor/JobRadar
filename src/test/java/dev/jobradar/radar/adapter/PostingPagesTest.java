package dev.jobradar.radar.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.posting.PostingField;
import dev.jobradar.radar.presence.PageVerdict;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** A posting's own page judged from the archive, without HTTP (ADR-0026, ADR-0012). */
class PostingPagesTest {

    private static final String PAGE =
            "https://careers.ing.com/en/job/bucharest/senior-java-developer-ing-hubs-romania/3121/45356778048";

    // Reading needs neither the transport nor the archive: only the exchange it is given.
    private final PostingPages pages = new PostingPages(null, null, null);

    @Test
    void describesAPostingItsPageMarksUp() {
        PostingPages.Reading reading = pages.read(Archived.get(PAGE, "pages/ing-posting.html", "text/html"));

        assertThat(reading.verdict()).isEqualTo(PageVerdict.DESCRIBED);
        assertThat(reading.posting()).hasValueSatisfying(posting -> {
            assertThat(posting.title()).isEqualTo("Senior Java Developer @ING Hubs Romania");
            assertThat(posting.description())
                    .hasValueSatisfying(text -> assertThat(text).isNotBlank());
            assertThat(posting.published().map(date -> date.at())).contains(Instant.parse("2026-09-29T00:00:00Z"));
            assertThat(posting.employer()).contains("ING Hubs");
            assertThat(posting.country()).contains("RO");
            assertThat(posting.fields())
                    .as("the requisition the employer's ATS knows the posting by")
                    .containsEntry(PostingField.IDENTIFIER, "REQ-10117860");
        });
    }

    @Test
    void endsAPostingWhosePageIsGone() {
        assertThat(pages.read(Archived.notFound(PAGE)).verdict()).isEqualTo(PageVerdict.ABSENT);
    }

    @Test
    void endsAPostingValidThroughADayAlreadyPast() {
        String page = markedUp("\"validThrough\": \"2026-09-27\"");

        assertThat(pages.read(Archived.getText(PAGE, page, "text/html")).verdict())
                .as("received on 30 September")
                .isEqualTo(PageVerdict.EXPIRED);
    }

    @Test
    void takesADateWithoutATimeAsValidThroughTheEndOfThatDay() {
        String page = markedUp("\"validThrough\": \"2026-09-30\"");

        assertThat(pages.read(Archived.getText(PAGE, page, "text/html")).verdict())
                .isEqualTo(PageVerdict.DESCRIBED);
    }

    @Test
    void readsAClosingInWordsOnlyWithoutMarkup() {
        String closed =
                "<html><body><h1>Senior Java Developer</h1><p>This job is no longer available.</p></body></html>";
        String romanian = "<html><body><p>Ne pare rău, anunțul a expirat.</p></body></html>";
        String open = "<html><body><p>Apply now: Java, Spring, Kafka.</p></body></html>";

        assertThat(pages.read(Archived.getText(PAGE, closed, "text/html")).verdict())
                .isEqualTo(PageVerdict.CLOSED_TEXT);
        assertThat(pages.read(Archived.getText(PAGE, romanian, "text/html")).verdict())
                .isEqualTo(PageVerdict.CLOSED_TEXT);
        assertThat(pages.read(Archived.getText(PAGE, open, "text/html")).verdict())
                .as("a page without markup that says nothing proves nothing either way")
                .isEqualTo(PageVerdict.PRESENT);
    }

    @Test
    void tellsARedirectToTheSearchFromOneToAnotherPosting() {
        String page = "<html><body><h1>Search jobs</h1></body></html>";

        assertThat(pages.read(Archived.redirected(PAGE, "https://careers.ing.com/en/search-jobs", page))
                        .verdict())
                .isEqualTo(PageVerdict.MOVED_AWAY);
        assertThat(pages.read(Archived.redirected(
                                PAGE, "https://careers.ing.com/en/job/bucharest/java-developer/3121/1", page))
                        .verdict())
                .isEqualTo(PageVerdict.PRESENT);
    }

    private static String markedUp(String validThrough) {
        return """
                <html><head><script type="application/ld+json">
                {"@context": "https://schema.org/", "@type": "JobPosting", "title": "Java Developer",
                 "datePosted": "2026-09-01", %s}
                </script></head><body></body></html>""".formatted(validThrough);
    }
}
