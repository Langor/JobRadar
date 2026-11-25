package dev.jobradar.radar.report;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.PostingId;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A vacancy assembled from the postings of its group. */
class VacancyGroupsTest {

    private static final Instant NOW = Instant.parse("2026-10-05T09:00:00Z");
    private static final RuleSetVersionId PROFILE = new RuleSetVersionId(7);

    @Test
    void showsTheEmployersOwnPostingAndPointsToTheOthers() {
        VacancyGroups.Member own = member(1, true, true, 800, true, "jobs.example.org", Map.of());
        VacancyGroups.Member copy = member(2, false, false, 3000, true, "hipo.ro", Map.of());

        Vacancy vacancy = VacancyGroups.vacancy(List.of(copy, own));

        assertThat(vacancy.posting()).isEqualTo(new PostingId(1));
        assertThat(vacancy.postings()).containsExactly(new PostingId(1), new PostingId(2));
        assertThat(vacancy.alsoOn()).extracting(Vacancy.Elsewhere::source).containsExactly("hipo.ro");
        assertThat(vacancy.scores().get(PROFILE).total()).isEqualTo(1);
    }

    @Test
    void takesWhatTheEmployersPostingLeavesUnknownFromACopyButNeverItsLevel() {
        VacancyGroups.Member own = member(
                1,
                true,
                true,
                800,
                true,
                "jobs.example.org",
                Map.of("work_arrangement", "unknown", "seniority", "unknown"));
        VacancyGroups.Member copy = member(
                2, false, false, 300, true, "hipo.ro", Map.of("work_arrangement", "hybrid", "seniority", "senior"));

        Vacancy vacancy = VacancyGroups.vacancy(List.of(own, copy));

        assertThat(vacancy.attribute("work_arrangement")).isEqualTo("hybrid");
        assertThat(vacancy.filledFrom()).containsEntry("work_arrangement", "hipo.ro");
        assertThat(vacancy.unknownBecause()).doesNotContainKey("work_arrangement");
        // The profile excludes by level with the leading posting's score; a level read elsewhere would slip past it.
        assertThat(vacancy.attribute("seniority")).isEqualTo("unknown");
        assertThat(MarkdownReport.where(vacancy)).isEqualTo("Bucharest, hybrid (hipo.ro)");
    }

    @Test
    void takesNoOnSiteFromABoardOfManyEmployersWhichSaysItOfEverything() {
        VacancyGroups.Member own =
                member(1, true, true, 800, true, "jobs.example.org", Map.of("work_arrangement", "unknown"));
        VacancyGroups.Member copy =
                member(2, false, false, 300, true, "peviitor.ro", Map.of("work_arrangement", "onsite"));

        Vacancy vacancy = VacancyGroups.vacancy(List.of(own, copy));

        assertThat(vacancy.attribute("work_arrangement")).isEqualTo("unknown");
        assertThat(vacancy.filledFrom()).isEmpty();
    }

    @Test
    void datesTheVacancyByTheEmployerAndAgesItByItsEarliestPosting() {
        Vacancy own = alone(1, Optional.of(NOW.minus(Duration.ofDays(28))), NOW.minus(Duration.ofDays(5)), 2);
        // The board of many employers re-dated its copy and saw it first.
        Vacancy copy = alone(2, Optional.of(NOW.minus(Duration.ofDays(2))), NOW.minus(Duration.ofDays(6)), 1);

        Vacancy vacancy = VacancyGroups.vacancy(List.of(
                new VacancyGroups.Member(own, 9, true, true, 800, true, "jobs.example.org"),
                new VacancyGroups.Member(copy, 9, false, false, 0, true, "himalayas.app")));

        assertThat(vacancy.published()).contains(NOW.minus(Duration.ofDays(28)));
        assertThat(vacancy.firstSeen()).isEqualTo(NOW.minus(Duration.ofDays(6)));
        assertThat(vacancy.firstSeenRun()).isEqualTo(new RunId(1));
    }

    @Test
    void takesACopysDateOnlyWhenTheEmployerGivesNoneAndItIsNoLaterThanTheVacancyWasSeen() {
        Vacancy own = alone(1, Optional.empty(), NOW.minus(Duration.ofDays(5)), 2);
        // A board that stamps each page with the day it serves it, first read today.
        Vacancy stamped = alone(2, Optional.of(NOW), NOW, 7);
        Vacancy dated = alone(3, Optional.of(NOW.minus(Duration.ofDays(8))), NOW.minus(Duration.ofDays(4)), 3);

        Vacancy restamped = VacancyGroups.vacancy(List.of(
                new VacancyGroups.Member(own, 9, true, true, 800, true, "jobs.example.org"),
                new VacancyGroups.Member(stamped, 9, false, false, 300, true, "hipo.ro")));
        Vacancy earlier = VacancyGroups.vacancy(List.of(
                new VacancyGroups.Member(own, 9, true, true, 800, true, "jobs.example.org"),
                new VacancyGroups.Member(dated, 9, false, false, 300, true, "himalayas.app")));

        assertThat(restamped.published()).isEmpty();
        assertThat(earlier.published()).contains(NOW.minus(Duration.ofDays(8)));
    }

    @Test
    void datesAVacancyByItsFirstListingOnABoardThatStatesNoDatesUnlessAPostingStatesOne() {
        // A board that states no dates and is read whole, first listing the vacancy three days ago.
        Vacancy listed = alone(1, Optional.empty(), NOW.minus(Duration.ofDays(3)), 4);
        Vacancy copy = alone(2, Optional.of(NOW.minus(Duration.ofDays(6))), NOW.minus(Duration.ofDays(2)), 5);

        Vacancy alone = VacancyGroups.vacancy(
                List.of(new VacancyGroups.Member(listed, 9, false, true, 500, true, "joberty.com", true)));
        Vacancy withACopy = VacancyGroups.vacancy(List.of(
                new VacancyGroups.Member(listed, 9, false, true, 500, true, "joberty.com", true),
                new VacancyGroups.Member(copy, 9, false, false, 300, true, "himalayas.app")));

        assertThat(alone.published()).contains(NOW.minus(Duration.ofDays(3)));
        assertThat(alone.publishedOnFirstReading()).isTrue();
        assertThat(withACopy.published()).as("a date a posting states wins").contains(NOW.minus(Duration.ofDays(6)));
        assertThat(withACopy.publishedOnFirstReading()).isFalse();
        // On any other board a posting that states no date stays undated.
        assertThat(VacancyGroups.vacancy(
                                List.of(new VacancyGroups.Member(listed, 9, false, true, 500, true, "example.org")))
                        .published())
                .isEmpty();
    }

    @Test
    void goesWhenTheEmployersPostingGoesWhateverACopyStillShows() {
        Vacancy own = gone(alone(1, Optional.empty(), NOW.minus(Duration.ofDays(9)), 1), NOW.minus(Duration.ofDays(1)));
        Vacancy copy = alone(2, Optional.empty(), NOW.minus(Duration.ofDays(9)), 1);

        Vacancy vacancy = VacancyGroups.vacancy(List.of(
                new VacancyGroups.Member(own, 9, true, true, 800, false, "jobs.example.org"),
                new VacancyGroups.Member(copy, 9, false, false, 0, true, "peviitor.ro")));

        // An incomplete listing is no evidence of absence, and none of presence over a listing that is (ADR-0005).
        assertThat(vacancy.goneAt()).contains(NOW.minus(Duration.ofDays(1)));
    }

    @Test
    void staysWhileAnyCopyIsShownWhenNoListingOfItIsComplete() {
        Vacancy first =
                gone(alone(1, Optional.empty(), NOW.minus(Duration.ofDays(9)), 1), NOW.minus(Duration.ofDays(1)));
        Vacancy second = alone(2, Optional.empty(), NOW.minus(Duration.ofDays(9)), 1);

        Vacancy vacancy = VacancyGroups.vacancy(List.of(
                new VacancyGroups.Member(first, 9, false, false, 0, false, "hipo.ro"),
                new VacancyGroups.Member(second, 9, false, false, 0, true, "peviitor.ro")));

        assertThat(vacancy.goneAt()).isEmpty();
    }

    private static VacancyGroups.Member member(
            long posting,
            boolean ofCompany,
            boolean complete,
            int described,
            boolean active,
            String source,
            Map<String, String> attributes) {
        Map<String, List<String>> values = new HashMap<>(
                Map.of("city", List.of("bucharest"), "country", List.of("RO"), "role_family", List.of("backend")));
        attributes.forEach((attribute, value) -> values.put(attribute, List.of(value)));
        Map<String, String> unknown = new HashMap<>();
        attributes.forEach((attribute, value) -> {
            if (value.equals("unknown")) {
                unknown.put(attribute, "nothing in the posting says");
            }
        });
        Vacancy vacancy = new Vacancy(
                new PostingId(posting),
                "Senior Java Developer",
                Optional.of("https://" + source + "/" + posting),
                Optional.of("Example"),
                "board:" + source,
                List.of(),
                Optional.of(NOW.minus(Duration.ofDays(3))),
                NOW.minus(Duration.ofDays(3)),
                new RunId(5),
                values,
                unknown,
                Map.of(PROFILE, new Vacancy.Scored(Optional.empty(), (int) posting, List.of())),
                List.of(),
                NOW,
                Optional.empty(),
                List.of());
        return new VacancyGroups.Member(vacancy, 9, ofCompany, complete, described, active, source);
    }

    private static Vacancy alone(long posting, Optional<Instant> published, Instant firstSeen, long firstRun) {
        return new Vacancy(
                new PostingId(posting),
                "Senior Java Developer",
                Optional.empty(),
                Optional.of("Example"),
                "board:" + posting,
                List.of(),
                published,
                firstSeen,
                new RunId(firstRun),
                Map.of(),
                Map.of(),
                Map.of(),
                List.of(),
                NOW,
                Optional.empty(),
                List.of());
    }

    private static Vacancy gone(Vacancy vacancy, Instant at) {
        return new Vacancy(
                vacancy.posting(),
                vacancy.title(),
                vacancy.url(),
                vacancy.employer(),
                vacancy.board(),
                vacancy.locations(),
                vacancy.published(),
                vacancy.firstSeen(),
                vacancy.firstSeenRun(),
                vacancy.attributes(),
                vacancy.unknownBecause(),
                vacancy.scores(),
                vacancy.flags(),
                at.minus(Duration.ofDays(1)),
                Optional.of(at),
                vacancy.changes());
    }
}
