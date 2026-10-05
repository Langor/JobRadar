package dev.jobradar.radar.posting;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.posting.CrossSourceLinks.Candidate;
import dev.jobradar.radar.posting.CrossSourceLinks.Evidence;
import dev.jobradar.radar.posting.CrossSourceLinks.Link;
import dev.jobradar.radar.posting.CrossSourceLinks.Recorded;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The rules that decide which postings are one position, on the shapes the archive holds. */
class CrossSourceLinksTest {

    private static final long COMPANY = 1;
    private static final long AGGREGATOR = 2;
    private static final long JOB_BOARD = 3;

    @Test
    void linksACopyWhoseAddressLeadsToAPostingOfAnotherBoard() {
        // The aggregator links the employer's posting on another host of the same service.
        Candidate original = company(10, "744000152664779", "https://jobs.vendor.example.com/Endava/744000152664779");
        Candidate copy = aggregator(20, "https://www.vendor.example.com/Endava/744000152664779");

        List<Link> links = CrossSourceLinks.find(List.of(original, copy), List.of());

        assertThat(links).singleElement().satisfies(link -> {
            assertThat(link.from()).isEqualTo(20);
            assertThat(link.to()).isEqualTo(10);
            assertThat(link.evidence()).isEqualTo(Evidence.ADDRESS);
        });
    }

    @Test
    void takesAShortIdentifierOnlyOnTheSameHost() {
        Candidate bank = company(10, "75930", "https://careers.bank.example.org/job/75930");
        Candidate sameHost = aggregator(20, "https://careers.bank.example.org/#/professional/job/75930");
        // Another tenant of a hosted service numbers its postings too.
        Candidate otherTenant = aggregator(21, "https://other.bank.example.org/job/75930");

        List<Link> links = CrossSourceLinks.find(List.of(bank, sameHost, otherTenant), List.of());

        assertThat(links).extracting(Link::from).containsExactly(20L);
    }

    @Test
    void findsAnIdentifierOnlyWhole() {
        Candidate bank = company(10, "75930", "https://careers.bank.example.org/job/75930");
        Candidate longer = aggregator(20, "https://careers.bank.example.org/job/759301");

        assertThat(CrossSourceLinks.find(List.of(bank, longer), List.of())).isEmpty();
    }

    @Test
    void linksPostingsAlikeOnTwoBoardsThatHaveOneEach() {
        Candidate original = alike(10, COMPANY, "company:ntt|senior backend engineer spring security", Set.of());
        Candidate copy = alike(20, AGGREGATOR, "company:ntt|senior backend engineer spring security", Set.of());

        assertThat(CrossSourceLinks.find(List.of(original, copy), List.of()))
                .singleElement()
                .satisfies(link -> {
                    assertThat(link.from()).isEqualTo(20);
                    assertThat(link.evidence()).isEqualTo(Evidence.SIMILARITY);
                    assertThat(link.detail())
                            .containsEntry("key", "company:ntt|senior backend engineer spring security");
                });
    }

    @Test
    void linksNoneOfManyAlikePostings() {
        // Nine "Senior Java Developer" at one employer on each of two boards are nine positions, or fewer: a guess.
        String key = "company:endava|senior java developer";
        List<Candidate> postings = List.of(
                alike(10, COMPANY, key, Set.of("bucharest")),
                alike(11, COMPANY, key, Set.of("cluj-napoca")),
                alike(20, AGGREGATOR, key, Set.of("bucharest")),
                alike(30, JOB_BOARD, key, Set.of("bucharest")));

        // The two boards with one each are alike between themselves, and only they are linked.
        assertThat(CrossSourceLinks.find(postings, List.of()))
                .singleElement()
                .satisfies(link -> assertThat(Set.of(link.from(), link.to())).containsExactlyInAnyOrder(20L, 30L));
    }

    @Test
    void linksNoPostingsInPlacesThatContradictEachOther() {
        String key = "company:bank|personal banker";
        Candidate brussels = alike(10, COMPANY, key, Set.of("brussels"));
        Candidate ghent = alike(20, AGGREGATOR, key, Set.of("ghent"));

        assertThat(CrossSourceLinks.find(List.of(brussels, ghent), List.of())).isEmpty();
    }

    @Test
    void neverPutsTwoPostingsOfOneBoardInOneGroup() {
        // A copy already linked to one posting of the employer's board is alike another posting of that board.
        Candidate first = company(10, "744000000000001", "https://jobs.vendor.example.com/Bank/744000000000001");
        Candidate second = alike(11, COMPANY, "company:bank|java developer", Set.of());
        Candidate copy = new Candidate(
                20,
                AGGREGATOR,
                true,
                "copy-20",
                Optional.of("https://www.vendor.example.com/Bank/744000000000001"),
                Optional.of("company:bank|java developer"),
                Set.of(),
                true);

        List<Link> links = CrossSourceLinks.find(List.of(first, second, copy), List.of());

        assertThat(links).extracting(Link::to).containsExactly(10L);
    }

    @Test
    void linksByAnIdentifierOnlyWhereOneBoardHasOnePostingHoldingIt() {
        Candidate careers = company(10, "careers-page-1", "https://careers.bank.example.org/job/1")
                .withEmployer("company:bank", "REQ-10121972");
        Candidate one = aggregator(20, "https://bank.ats.example.net/job/Java-Engineer_REQ-10121972")
                .withEmployer("company:bank", null);
        // Two postings of one board hold it: the ATS lists a posting once per city, "-1" the second.
        Candidate first = new Candidate(
                        30,
                        JOB_BOARD,
                        true,
                        "ats/Java_REQ-10121972",
                        Optional.empty(),
                        Optional.empty(),
                        Set.of(),
                        true)
                .withEmployer("company:bank", null);
        Candidate second = new Candidate(
                        31,
                        JOB_BOARD,
                        true,
                        "ats/Java_REQ-10121972-1",
                        Optional.empty(),
                        Optional.empty(),
                        Set.of(),
                        true)
                .withEmployer("company:bank", null);
        Candidate anotherEmployer = aggregator(40, "https://other.ats.example.net/job/Dev_REQ-10121972")
                .withEmployer("company:other", null);

        List<Link> links = CrossSourceLinks.find(List.of(careers, one, first, second, anotherEmployer), List.of());

        assertThat(links).singleElement().satisfies(link -> {
            assertThat(link.from()).isEqualTo(20);
            assertThat(link.to()).isEqualTo(10);
            assertThat(link.evidence()).isEqualTo(Evidence.IDENTIFIER);
        });
    }

    @Test
    void linksNoPostingsWhoseTitlesNameArrangementsThatContradict() {
        String key = "company:crowdstrike|software engineering manager identity protection";
        Candidate hybrid = alike(10, COMPANY, key, Set.of()).withTitleArrangement("hybrid");
        Candidate remote = alike(20, AGGREGATOR, key, Set.of()).withTitleArrangement("remote");
        Candidate silent = alike(30, JOB_BOARD, key, Set.of());

        // Two positions posted apart; a third title naming neither could be a copy of either, so it joins none.
        assertThat(CrossSourceLinks.find(List.of(hybrid, remote, silent), List.of()))
                .isEmpty();
        assertThat(CrossSourceLinks.find(List.of(hybrid, silent), List.of())).hasSize(1);
    }

    @Test
    void continuesAPostingItsBoardPublishedAgainWithinTheWindow() {
        String key = "company:endava|senior java developer";
        Instant lastSeen = Instant.parse("2026-10-01T09:00:00Z");
        Candidate left = alike(10, COMPANY, key, Set.of())
                .withListing(new CrossSourceLinks.Listed(true, Instant.parse("2026-09-01T09:00:00Z"), lastSeen));
        Candidate again = alike(11, COMPANY, key, Set.of())
                .withListing(new CrossSourceLinks.Listed(false, lastSeen.plus(Duration.ofDays(2)), lastSeen));
        Candidate tooLate = alike(12, COMPANY, "company:endava|java developer", Set.of())
                .withListing(new CrossSourceLinks.Listed(true, lastSeen.minus(Duration.ofDays(60)), lastSeen));
        Candidate muchLater = alike(13, COMPANY, "company:endava|java developer", Set.of())
                .withListing(new CrossSourceLinks.Listed(false, lastSeen.plus(Duration.ofDays(20)), lastSeen));

        List<Link> links = CrossSourceLinks.find(List.of(left, again, tooLate, muchLater), List.of());

        assertThat(links).singleElement().satisfies(link -> {
            assertThat(link.from()).isEqualTo(11);
            assertThat(link.to()).isEqualTo(10);
            assertThat(link.evidence()).isEqualTo(Evidence.CONTINUATION);
        });
    }

    @Test
    void separatesAContinuationWhenTheEarlierPostingComesBack() {
        Map<Long, Long> current = Map.of(10L, 100L, 11L, 100L);
        List<Recorded> continued = List.of(new Recorded(11, 10, true));

        assertThat(CrossSourceLinks.groups(current, continued, Set.of(11L)).get(10L))
                .isEqualTo(100L);
        assertThat(CrossSourceLinks.groups(current, continued, Set.of(11L)).get(11L))
                .isEqualTo(100L);
        // Both listed again: the board shows two positions.
        assertThat(CrossSourceLinks.groups(current, continued, Set.of(10L, 11L)).get(11L))
                .isNegative();
    }

    @Test
    void joinsTwoCopiesOfOneAggregatorOnStrongEvidenceOnly() {
        // The aggregator lists one position twice: once by the employer's careers site, once by its ATS.
        Candidate careers = company(
                        10,
                        "careers.bank.example.org/job/45356778048",
                        "https://careers.bank.example.org/job/45356778048")
                .withEmployer("company:bank", "REQ-10117860");
        Candidate bySite = aggregator(20, "https://careers.bank.example.org/job/45356778048")
                .withEmployer("company:bank", null);
        Candidate byAts = aggregator(21, "https://bank.ats.example.net/job/Senior-Java-Developer_REQ-10117860")
                .withEmployer("company:bank", null);

        assertThat(CrossSourceLinks.find(List.of(careers, bySite, byAts), List.of()))
                .extracting(Link::from)
                .containsExactlyInAnyOrder(20L, 21L);
    }

    @Test
    void addsNothingTheRecordedLinksHoldAlready() {
        Candidate original = alike(10, COMPANY, "company:ntt|java developer", Set.of());
        Candidate copy = alike(20, AGGREGATOR, "company:ntt|java developer", Set.of());

        assertThat(CrossSourceLinks.find(List.of(original, copy), List.of(new Recorded(10, 20))))
                .isEmpty();
    }

    @Test
    void groupsLinkedPostingsUnderTheGroupTheirEarliestPostingHas() {
        Map<Long, Long> current = Map.of(10L, 100L, 20L, 200L, 30L, 300L);

        Map<Long, Long> groups = CrossSourceLinks.groups(current, List.of(new Recorded(20, 10)));

        assertThat(groups).containsEntry(10L, 100L).containsEntry(20L, 100L).containsEntry(30L, 300L);
    }

    @Test
    void givesASetThatLostItsGroupANewOne() {
        // Two postings once grouped and no longer linked: the earlier keeps the group, the later gets a new one.
        Map<Long, Long> current = Map.of(10L, 100L, 20L, 100L);

        Map<Long, Long> groups = CrossSourceLinks.groups(current, List.of());

        assertThat(groups.get(10L)).isEqualTo(100L);
        assertThat(groups.get(20L)).isNegative();
    }

    @Test
    void comparesAddressesWithoutTheirSchemeEscapesAndEntities() {
        assertThat(CrossSourceLinks.canonical("https://Jobs.Example.org/job/Lead-Developer-%28Java-&amp;-Angular%29/1"))
                .isEqualTo("jobs.example.org/job/lead-developer-(java-&-angular)/1");
        assertThat(CrossSourceLinks.domain("jobs.vendor.example.com")).isEqualTo("example.com");
        assertThat(CrossSourceLinks.domain("careers.example.co.uk")).isEqualTo("example.co.uk");
    }

    private static Candidate company(long posting, String externalId, String url) {
        return new Candidate(posting, COMPANY, false, externalId, Optional.of(url), Optional.empty(), Set.of(), true);
    }

    private static Candidate aggregator(long posting, String url) {
        return new Candidate(posting, AGGREGATOR, true, url, Optional.of(url), Optional.empty(), Set.of(), true);
    }

    private static Candidate alike(long posting, long board, String key, Set<String> cities) {
        return new Candidate(
                posting,
                board,
                board != COMPANY,
                "posting-" + posting,
                Optional.empty(),
                Optional.of(key),
                cities,
                true);
    }
}
