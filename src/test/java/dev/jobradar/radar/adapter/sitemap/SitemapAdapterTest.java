package dev.jobradar.radar.adapter.sitemap;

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
import dev.jobradar.radar.posting.PostingId;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.posting.SeenPosting;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

class SitemapAdapterTest {

    private static final Board ERSTE = Archived.board(
            "sitemap:erstegroup-careers.com",
            "https://erstegroup-careers.com/sitemap.xml",
            ExtractionKind.SITEMAP,
            null,
            null);

    // The markup with the title gone, as every page of a board once read when its title came twice.
    private static final String UNTITLED = "<html><head><script type=\"application/ld+json\">"
            + "{\"@context\": \"https://schema.org\", \"@type\": \"JobPosting\", \"description\": \"Banking\"}"
            + "</script></head><body></body></html>";

    @Test
    void listsEveryPostingAndReadsTheOnesItsPagesWereFetchedFor() {
        Board board = Archived.board(
                "sitemap:careers.example.org",
                "https://careers.hootsuite.com/sitemap.xml",
                ExtractionKind.SITEMAP,
                null,
                null);

        Listing listing = new SchemaOrgSitemapAdapter()
                .parse(
                        board,
                        List.of(
                                Archived.get(
                                        "https://careers.hootsuite.com/sitemap.xml",
                                        "sitemap/sitemap.xml",
                                        "application/xml"),
                                Archived.get(
                                        "https://careers.hootsuite.com/jobs/senior-software-developer-backend-luxembourg",
                                        "sitemap/json-ld-posting.html",
                                        "text/html")));

        // A whole sitemap is a complete listing (ADR-0021 §1); pages that are not postings are not listed.
        assertThat(listing.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(listing.postings())
                .allSatisfy(posting -> assertThat(posting.externalId()).contains("/jobs/"));
        SeenPosting read = listing.postings().stream()
                .filter(posting -> posting.content().isPresent())
                .findFirst()
                .orElseThrow();
        assertThat(read.content().orElseThrow().title()).isNotBlank();
        assertThat(read.content().orElseThrow().description()).isPresent();
        assertThat(read.indexLastmod()).isPresent();
        // The rest are present, with what was read of them before still standing.
        assertThat(listing.postings())
                .filteredOn(posting -> posting.content().isEmpty())
                .isNotEmpty();
    }

    @Test
    void anAddressUnderAPathTheBoardExcludesIsNoPostingPage() {
        // One careers site keeps the pages about its professions under /jobs/ and its postings under /job-offers/.
        String sitemap = "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"
                + "<url><loc>https://careers.example.org/en/job-offers/java-developer-26000GHW-en</loc></url>"
                + "<url><loc>https://careers.example.org/en/jobs/legal/tax-expert</loc></url>"
                + "<url><loc>https://careers.example.org/en/jobs/risk/risk-analyst</loc></url>"
                + "</urlset>";
        List<ArchivedExchange> exchanges = List.of(
                Archived.getText("https://careers.example.org/sitemap.xml", sitemap, "application/xml"),
                Archived.getText("https://careers.example.org/en/jobs/legal/tax-expert", "<html></html>", "text/html"));

        Listing unfiltered = new SchemaOrgSitemapAdapter()
                .parse(
                        Archived.board(
                                "sitemap:careers.example.org",
                                "https://careers.example.org/sitemap.xml",
                                ExtractionKind.SITEMAP,
                                null,
                                null),
                        exchanges);
        Listing filtered = new SchemaOrgSitemapAdapter()
                .parse(
                        Archived.board(
                                "sitemap:careers.example.org",
                                "https://careers.example.org/sitemap.xml",
                                ExtractionKind.SITEMAP,
                                null,
                                null,
                                List.of("/en/jobs/")),
                        exchanges);

        assertThat(unfiltered.postings()).hasSize(3);
        assertThat(unfiltered.unreadPages().pages()).hasSize(1);
        assertThat(filtered.postings())
                .extracting(SeenPosting::externalId)
                .containsExactly("careers.example.org/en/job-offers/java-developer-26000ghw-en");
        assertThat(filtered.unreadPages().any())
                .as("a page that is no posting page is not one that failed to read")
                .isFalse();
    }

    @Test
    void readsTheLegacyNamespaceAndMicrodataWithSeveralAddresses() {
        Board board = Archived.board(
                "sitemap:careers.nttdata.ro",
                "https://careers.nttdata.ro/sitemap.xml",
                ExtractionKind.SITEMAP,
                null,
                null);
        String page = "https://careers.nttdata.ro/nttdataromania/job/Cluj-Senior-Backend-Software-Engineer-with-Kotlin"
                + "/1436745533/";

        Listing listing = new SchemaOrgSitemapAdapter()
                .parse(
                        board,
                        List.of(
                                Archived.get(
                                        "https://careers.nttdata.ro/sitemap.xml",
                                        "sitemap/legacy-namespace-sitemap.xml",
                                        "application/xml"),
                                Archived.get(page, "sitemap/microdata-posting.html", "text/html")));

        // Read as the pre-2006 Google namespace, not as an empty document (ADR-0021 addendum).
        assertThat(listing.postings()).hasSize(4);
        PostingDraft draft = listing.postings().stream()
                .flatMap(posting -> posting.content().stream())
                .findFirst()
                .orElseThrow();
        assertThat(draft.title()).isEqualTo("Java Developer with GraphQL");
        assertThat(draft.locations()).contains("Cluj, RO", "Bucuresti, RO", "Remote, RO");
        assertThat(draft.country())
                .as("the code after the city, in the one shape SuccessFactors addresses take")
                .contains("RO");
        assertThat(draft.published()).isPresent();
        assertThat(draft.description()).isPresent();
    }

    @Test
    void readsATitleTheMicrodataStatesOnceForEachLayout() {
        Board board = Archived.board(
                "sitemap:erstegroup-careers.com",
                "https://erstegroup-careers.com/sitemap.xml",
                ExtractionKind.SITEMAP,
                null,
                null);
        String pages = "https://erstegroup-careers.com/bcr/job/";

        Listing listing = new SchemaOrgSitemapAdapter()
                .parse(
                        board,
                        List.of(
                                Archived.get(
                                        "https://erstegroup-careers.com/sitemap.xml",
                                        "sitemap/doubled-title-sitemap.xml",
                                        "application/xml"),
                                Archived.get(
                                        pages + "Bucuresti-Corporate-Relationship-Manager/1442661433/",
                                        "sitemap/doubled-title-posting.html",
                                        "text/html"),
                                Archived.get(
                                        pages + "Bucuresti-Corporate-Relationship-Manager/1442661533/",
                                        "sitemap/doubled-title-posting.html",
                                        "text/html"),
                                Archived.get(
                                        pages + "Cluj-Corporate-Relationship-Manager/1405441333/",
                                        "sitemap/doubled-title-posting.html",
                                        "text/html")));

        // The same title for the desktop and the mobile layout is one title, not a list that reads as none: every
        // page of a run once read that way, and the board failed as if its template had changed.
        assertThat(listing.postings())
                .hasSize(3)
                .allSatisfy(posting -> assertThat(posting.content()).hasValueSatisfying(draft -> {
                    assertThat(draft.title()).isEqualTo("Corporate Relationship Manager");
                    assertThat(draft.locations()).containsExactly("Bucuresti, Romania");
                    assertThat(draft.published()).isPresent();
                    assertThat(draft.description())
                            .hasValueSatisfying(text -> assertThat(text).contains("Fluency in English"));
                }));
    }

    @Test
    void keepsWhyAPageDescribedNoPostingAndStillListsTheBoard() {
        String pages = "https://erstegroup-careers.com/bcr/job/";

        Listing listing = new SchemaOrgSitemapAdapter()
                .parse(
                        ERSTE,
                        List.of(
                                Archived.get(
                                        "https://erstegroup-careers.com/sitemap.xml",
                                        "sitemap/doubled-title-sitemap.xml",
                                        "application/xml"),
                                Archived.get(
                                        pages + "Bucuresti-Corporate-Relationship-Manager/1442661433/",
                                        "sitemap/doubled-title-posting.html",
                                        "text/html"),
                                Archived.getText(
                                        pages + "Bucuresti-Corporate-Relationship-Manager/1442661533/",
                                        UNTITLED,
                                        "text/html"),
                                Archived.getText(
                                        pages + "Cluj-Corporate-Relationship-Manager/1405441333/",
                                        "<html><body><h1>Search our jobs</h1></body></html>",
                                        "text/html")));

        // Two of three pages failing leaves the board standing, and says so: unseen, such pages once hid for weeks.
        assertThat(listing.postings()).hasSize(3);
        assertThat(listing.unreadPages().read()).isEqualTo(3);
        assertThat(listing.unreadPages().pages())
                .extracting(page -> page.address().toString())
                .containsExactly(
                        pages + "Bucuresti-Corporate-Relationship-Manager/1442661533/",
                        pages + "Cluj-Corporate-Relationship-Manager/1405441333/");
        assertThat(listing.unreadPages().reasons())
                .containsOnlyKeys("A JobPosting without a title on the page", "the page carries no posting");
        assertThat(listing.unreadPages().summary(1))
                .startsWith("2 of 3 posting pages described no posting: ")
                .endsWith("(1); 1 other reason(s)");
    }

    @Test
    void failsABoardWhosePagesAllDescribeNothingWithTheFirstPagesReason() {
        String pages = "https://erstegroup-careers.com/bcr/job/";

        assertThatThrownBy(() -> new SchemaOrgSitemapAdapter()
                        .parse(
                                ERSTE,
                                List.of(
                                        Archived.get(
                                                "https://erstegroup-careers.com/sitemap.xml",
                                                "sitemap/doubled-title-sitemap.xml",
                                                "application/xml"),
                                        Archived.getText(
                                                pages + "Bucuresti-Corporate-Relationship-Manager/1442661433/",
                                                UNTITLED,
                                                "text/html"),
                                        Archived.getText(
                                                pages + "Bucuresti-Corporate-Relationship-Manager/1442661533/",
                                                UNTITLED,
                                                "text/html"),
                                        Archived.getText(
                                                pages + "Cluj-Corporate-Relationship-Manager/1405441333/",
                                                UNTITLED,
                                                "text/html"))))
                .isInstanceOf(UnreadableListing.class)
                .hasMessage("None of the 3 posting pages of sitemap:erstegroup-careers.com could be read; the first, "
                        + pages + "Bucuresti-Corporate-Relationship-Manager/1442661433/"
                        + ": A JobPosting without a title on the page");
    }

    @Test
    void readsLabelledPairsFromAPageRequestedInEnglish() {
        Board board = Archived.board(
                "sitemap:jobs.worldline.com",
                "https://jobs.worldline.com/sitemap.xml",
                ExtractionKind.SITEMAP,
                "labelled-pairs",
                null);

        Listing listing = new LabelledPairsSitemapAdapter()
                .parse(
                        board,
                        List.of(
                                Archived.get(
                                        "https://jobs.worldline.com/sitemap.xml",
                                        "sitemap/labelled-pairs-sitemap.xml",
                                        "application/xml"),
                                Archived.get(
                                        "https://jobs.worldline.com/job/Bucharest-BI-developer-B/1370485357/?locale=en_US",
                                        "sitemap/labelled-pairs-posting.html",
                                        "text/html")));

        PostingDraft draft = listing.postings().getFirst().content().orElseThrow();
        assertThat(draft.title()).isEqualTo("BI developer");
        assertThat(draft.locations()).containsExactly("Romania - Bucharest");
        assertThat(draft.country()).contains("RO");
        assertThat(draft.fields())
                .containsEntry(PostingField.WORKPLACE, "Hybrid")
                .containsEntry(PostingField.EMPLOYMENT_TYPE, "Permanent");
        assertThat(draft.published()).isPresent();
        assertThat(draft.url().orElseThrow().toString()).doesNotContain("locale=");
    }

    @Test
    void readsLabelledPairsInTheLanguageThePostingWasPublishedIn() {
        // A posting published in German or French answers in that language whatever locale was asked for.
        Board board = Archived.board(
                "sitemap:jobs.worldline.com",
                "https://jobs.worldline.com/sitemap.xml",
                ExtractionKind.SITEMAP,
                "labelled-pairs",
                null);
        String german = "https://jobs.worldline.com/MeTS/job/Aachen-Legal-Counsel-MeTS-NW/1369005857/";
        String french = "https://jobs.worldline.com/MeTS/job/Lyon-Alternance-DevOps-69/1354457857/";
        String sitemap = "<urlset xmlns=\"http://www.google.com/schemas/sitemap/0.9\">"
                + "<url><loc>" + german + "</loc><lastmod>2026-10-09</lastmod></url>"
                + "<url><loc>" + french + "</loc><lastmod>2026-10-09</lastmod></url></urlset>";

        Listing listing = new LabelledPairsSitemapAdapter()
                .parse(
                        board,
                        List.of(
                                Archived.getText("https://jobs.worldline.com/sitemap.xml", sitemap, "application/xml"),
                                Archived.redirected(
                                        german + "?locale=en_US",
                                        "https://jobs.worldline.com/MeTS/job/Aachen-Legal-Counsel-MeTS-NW/304717-de_DE/"
                                                + "?locale=en_US",
                                        fixture("sitemap/labelled-pairs-posting-de.html")),
                                Archived.redirected(
                                        french + "?locale=en_US",
                                        "https://jobs.worldline.com/MeTS/job/Lyon-Alternance-DevOps-69/302956-fr_FR/"
                                                + "?locale=en_US",
                                        fixture("sitemap/labelled-pairs-posting-fr.html"))));

        assertThat(listing.unreadPages().any()).isFalse();
        PostingDraft inGerman = listing.postings().get(0).content().orElseThrow();
        assertThat(inGerman.title()).isEqualTo("Legal Counsel - Employment & Labour Law DACH (m/w/d) - MeTS");
        assertThat(inGerman.locations()).containsExactly("Germany - Aachen");
        assertThat(inGerman.country()).contains("DE");
        assertThat(inGerman.description().orElseThrow()).startsWith("Die Position");
        assertThat(inGerman.fields())
                .containsEntry(PostingField.WORKPLACE, "Hybrid")
                .containsEntry(PostingField.EMPLOYMENT_TYPE, "Permanent")
                .containsEntry(PostingField.DEPARTMENT, "Business Enablement");
        assertThat(inGerman.published().orElseThrow().at())
                .as("15.07.26 is the fifteenth of July")
                .isEqualTo(Instant.parse("2026-07-15T00:00:00Z"));
        assertThat(inGerman.url().orElseThrow()).isEqualTo(URI.create(german));
        PostingDraft inFrench = listing.postings().get(1).content().orElseThrow();
        assertThat(inFrench.title()).isEqualTo("Alternance - DevOps (F/H)");
        assertThat(inFrench.country()).contains("FR");
        assertThat(inFrench.fields())
                .containsEntry(PostingField.WORKPLACE, "Hybride")
                .containsEntry(PostingField.EMPLOYMENT_TYPE, "Apprentissage");
        assertThat(inFrench.published().orElseThrow().at())
                .as("05/06/2026 is the fifth of June in French, and would be the sixth of May read month first")
                .isEqualTo(Instant.parse("2026-06-05T00:00:00Z"));
    }

    @Test
    void doesNotReadAPageWithTheLabelsOfNoLanguageItKnows() {
        Board board = Archived.board(
                "sitemap:jobs.worldline.com",
                "https://jobs.worldline.com/sitemap.xml",
                ExtractionKind.SITEMAP,
                "labelled-pairs",
                null);
        String posting = "https://jobs.worldline.com/job/Madrid-Analista-M/1375550057/";
        String sitemap = "<urlset xmlns=\"http://www.google.com/schemas/sitemap/0.9\"><url><loc>" + posting
                + "</loc></url><url><loc>https://jobs.worldline.com/job/Bucharest-BI-developer-B/1370485357/</loc></url>"
                + "</urlset>";
        String spanish = fixture("sitemap/labelled-pairs-posting.html").replace("Request ID:", "ID de solicitud:");

        Listing listing = new LabelledPairsSitemapAdapter()
                .parse(
                        board,
                        List.of(
                                Archived.getText("https://jobs.worldline.com/sitemap.xml", sitemap, "application/xml"),
                                Archived.getText(posting + "?locale=en_US", spanish, "text/html")));

        // Listed and counted as unread, so a language that starts to appear shows in the report (invariant 11).
        assertThat(listing.postings())
                .allSatisfy(seen -> assertThat(seen.content()).isEmpty());
        assertThat(listing.unreadPages().pages()).hasSize(1);
    }

    @Test
    void namesAPageThatAnsweredWithNothingToReadButNotOneThatIsGone() {
        Board board = Archived.board(
                "sitemap:careers.example.org",
                "https://careers.example.org/sitemap.xml",
                ExtractionKind.SITEMAP,
                null,
                null);
        String sitemap = "<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">"
                + "<url><loc>https://careers.example.org/jobs/refused</loc></url>"
                + "<url><loc>https://careers.example.org/jobs/closed</loc></url>"
                + "<url><loc>https://careers.example.org/jobs/not-asked</loc></url></urlset>";

        Listing listing = new SchemaOrgSitemapAdapter()
                .parse(
                        board,
                        List.of(
                                Archived.getText("https://careers.example.org/sitemap.xml", sitemap, "application/xml"),
                                Archived.answered("https://careers.example.org/jobs/refused", 400),
                                Archived.notFound("https://careers.example.org/jobs/closed")));

        assertThat(listing.postings()).hasSize(3);
        assertThat(listing.unreadPages().pages())
                .as("a 404 says the posting is gone; a 400 says nothing, in every run it is asked")
                .extracting(page -> page.address().getPath() + ": " + page.reason())
                .containsExactly("/jobs/refused: the page answered 400 and nothing to read");
        assertThat(listing.unreadPages().summary(2))
                .isEqualTo("1 of 1 posting pages described no posting: the page answered 400 and nothing to read (1)");
    }

    private static String fixture(String path) {
        return new String(Archived.fixture(path), StandardCharsets.UTF_8);
    }

    @Test
    void readsAPhenomPageWithoutMarkupFromItsState() {
        PostingDraft draft = new SchemaOrgSitemapAdapter()
                .readPage(Archived.get(
                        "https://careers.adobe.com/us/en/job/R172261/2027-MBA-Intern-Product-Manager",
                        "sitemap/phenom-state-posting.html",
                        "text/html"))
                .orElseThrow();

        assertThat(draft.title()).isEqualTo("2027 MBA Intern – Product Manager");
        assertThat(draft.description())
                .hasValueSatisfying(
                        text -> assertThat(text).startsWith("The Opportunity").doesNotContain("<p>"));
        assertThat(draft.locations())
                .containsExactly(
                        "San Jose, California, United States of America",
                        "San Francisco, California, United States of America");
        assertThat(draft.country()).contains("US");
        assertThat(draft.published().orElseThrow().at()).isEqualTo(Instant.parse("2026-09-30T00:00:00Z"));
        assertThat(draft.fields())
                .containsEntry(PostingField.EMPLOYMENT_TYPE, "Full time")
                .doesNotContainKey(PostingField.WORKPLACE);
    }

    @Test
    void datesAPhenomPostingByTheDayItWasFirstPosted() {
        PostingDraft draft = new SchemaOrgSitemapAdapter()
                .readPage(Archived.get(
                        "https://careers.adobe.com/us/en/job/R164494/CAO-Strategy-and-Operations-Lead",
                        "sitemap/phenom-reposted-posting.html",
                        "text/html"))
                .orElseThrow();

        assertThat(draft.title()).isEqualTo("CAO Strategy and Operations Lead");
        // The markup says 18 September; the posting was first posted in February and reposted (ADR-0016 point 4).
        assertThat(draft.published().orElseThrow().at()).isEqualTo(Instant.parse("2026-02-02T00:00:00Z"));
        assertThat(draft.published().orElseThrow().source()).isEqualTo(PostingDraft.DateSource.PROVIDER_FIELD);
    }

    @Test
    void repairsDoubleEncodedMarkupAndTakesThePagesOwnArrangement() {
        PostingDraft draft = new SchemaOrgSitemapAdapter()
                .readPage(Archived.get(
                        "https://www.hipo.ro/locuri-de-munca/locuri_de_munca/272219/Vodafone-Romania/Accountant",
                        "sitemap/double-encoded-posting.html",
                        "text/html"))
                .orElseThrow();

        assertThat(draft.description())
                .hasValueSatisfying(text -> assertThat(text).contains("telecomunicații", "în Europa și Africa"));
        assertThat(draft.fields())
                .as("the page's table says Hybrid where its markup says TELECOMMUTE")
                .containsEntry(PostingField.WORKPLACE, "Hybrid");
    }

    @Test
    void opensASitemapTheSiteCompressed() throws IOException {
        Board board = Archived.board(
                "sitemap:careers.example.org",
                "https://careers.hootsuite.com/sitemap.xml.gz",
                ExtractionKind.SITEMAP,
                null,
                null);
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) {
            gzip.write(Archived.fixture("sitemap/sitemap.xml"));
        }

        Listing listing = new SchemaOrgSitemapAdapter()
                .parse(
                        board,
                        List.of(Archived.bytes(
                                "https://careers.hootsuite.com/sitemap.xml.gz",
                                packed.toByteArray(),
                                "application/x-gzip")));

        assertThat(listing.postings()).isNotEmpty();
    }

    @Test
    void learnsWhichPlacesInAddressesAreOutsideTheScope() {
        List<Postings.Known> known = List.of(
                known("careers.example.org/en/job/amsterdam/java-developer/1", "NL"),
                known("careers.example.org/en/job/amsterdam/backend-engineer/2", "NL"),
                known("careers.example.org/en/job/bucharest/java-developer/3", "RO"),
                known("careers.example.org/en/job/warsaw/java-developer/4", "PL"));

        ElsewhereByUrl elsewhere = ElsewhereByUrl.learn(known, List.of("RO"));

        assertThat(elsewhere.test(URI.create("https://careers.example.org/en/job/amsterdam/new/5")))
                .isTrue();
        assertThat(elsewhere.test(URI.create("https://careers.example.org/en/job/bucharest/new/6")))
                .isFalse();
        // Seen once only: not evidence enough to leave it unread (invariant 5).
        assertThat(elsewhere.test(URI.create("https://careers.example.org/en/job/warsaw/new/7")))
                .isFalse();
        assertThat(elsewhere.test(URI.create("https://careers.example.org/en/job/madrid/new/8")))
                .isFalse();
        assertThat(ElsewhereByUrl.learn(known, List.of())
                        .test(URI.create("https://careers.example.org/en/job/amsterdam/new/9")))
                .as("a board whose scope names no country filters nothing")
                .isFalse();
    }

    private static Postings.Known known(String externalId, String country) {
        return new Postings.Known(new PostingId(1), externalId, Optional.empty(), true, Optional.of(country));
    }
}
