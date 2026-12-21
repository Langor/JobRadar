package dev.jobradar.radar.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

class MarkdownReportTest {

    @Test
    void showsTheHostsFollowedAndTheBoardsCopiesPointToInTheCoverage() {
        Report report = new Report(
                Instant.parse("2026-10-05T09:00:00Z"),
                "Run 8.",
                List.of(),
                List.of(),
                List.of(
                        new Report.Coverage("peviitor:java", "many employers", "ok partial", 297, 0, List.of()),
                        new Report.Coverage(
                                "sitemap:careers.example.org",
                                "Example",
                                "ok full: complete; 45 of 385 posting pages described no posting",
                                385,
                                45,
                                List.of(
                                        new Reports.UnreadPage(
                                                "https://careers.example.org/job/Aachen-Payroll-(wmd)/1371/?locale=en_US",
                                                "the page carries no posting",
                                                9),
                                        new Reports.UnreadPage(
                                                "https://careers.example.org/job/Lyon-DevOps/1354/",
                                                "A JobPosting without a title on the page",
                                                1)))),
                List.of(
                        new Report.Followed("www.hipo.ro", "allowed", 80, 70, 4, 0),
                        new Report.Followed("careers.employer.example.org", "blocked", 3, 0, 0, 3)),
                List.of(),
                List.of(new Report.Proposal(
                        "workday", "ing/ICSGBLCOR", 18, "https://ing.wd3.myworkdayjobs.com/ICSGBLCOR/job/x_REQ-1")),
                Optional.empty());

        String markdown = MarkdownReport.render(report);

        assertThat(markdown)
                .contains("| Board | Employer | Outcome | Postings | Pages unread | Shown (both intents) |")
                .contains("| peviitor:java | many employers | ok partial | 297 |  | 0 |")
                .contains(
                        "| sitemap:careers.example.org | Example | ok full: complete; 45 of 385 posting pages described"
                                + " no posting | 385 | 45 | 0 |")
                .contains("### Pages that described no posting")
                .contains("<details><summary>sitemap:careers.example.org: 45 page(s)</summary>")
                .contains("| [/job/Aachen-Payroll-(wmd)/1371/ ↗]"
                        + "(<https://careers.example.org/job/Aachen-Payroll-(wmd)/1371/?locale=en_US>)"
                        + " | the page carries no posting | 9 |")
                .contains("| [/job/Lyon-DevOps/1354/ ↗](<https://careers.example.org/job/Lyon-DevOps/1354/>)"
                        + " | A JobPosting without a title on the page | 1 |")
                .contains("And 43 more, asked for no longer than these.")
                .doesNotContain("peviitor:java: ")
                .contains("### Pages the copies link to")
                .contains("83 pages on 2 hosts: 70 described their copy, 4 said it is closed or may be.")
                .contains("<details><summary>Every host (2)</summary>")
                .contains("| www.hipo.ro | 80 | 70 | 4 | 0 | allowed |")
                .contains("### Boards the copies point to, not configured")
                .contains("| workday | ing/ICSGBLCOR | 18 | [ing/ICSGBLCOR ↗]("
                        + "https://ing.wd3.myworkdayjobs.com/ICSGBLCOR/job/x_REQ-1) |");
    }

    @Test
    void statesTheMarketsDenominatorBeforeItsSharesAndHoldsEachProfileAgainstIt() {
        Reports.Market market = new Reports.Market(
                "romania-jvm",
                210,
                87,
                LocalDate.parse("2026-10-13"),
                LocalDate.parse("2026-11-11"),
                66,
                40,
                179,
                2,
                87,
                Optional.empty(),
                Optional.empty(),
                List.of(
                        new Reports.MarketSkill("java", 66, 100.0, 40, 100.0, OptionalDouble.of(0.0), true),
                        new Reports.MarketSkill("kafka", 22, 33.3, 8, 20.0, OptionalDouble.of(8.4), false),
                        new Reports.MarketSkill("maven", 12, 18.2, 6, 15.0, OptionalDouble.of(-6.0), false)),
                List.of(new Reports.ProfileStanding(
                        "city-office",
                        60,
                        6,
                        OptionalDouble.of(21.5),
                        48,
                        33,
                        9,
                        List.of("ci-cd (70%)", "agile (53%)"),
                        List.of("redis"))),
                Optional.empty());

        String markdown = MarkdownReport.render(report(Optional.of(market)));

        assertThat(markdown)
                .contains("## Market")
                .contains("Vacancies the gate `romania-jvm` counts, published 13 Oct to 11 Nov: **66** from **40**"
                        + " employers; 87 in the period of the same length before. Gate version 210, dictionary 87.")
                .contains("> 179 more passed the gate only because their place, role, stack, level or language is"
                        + " unknown; they are not counted")
                .contains("> 2 of the 66 state no publication date and are placed by the day they were first seen.")
                .contains("| Skill | Vacancies | Employers | Against the period before |")
                .contains("| java | 100% (66) | 100% (40) | noise |")
                .contains("| kafka | 33% (22) | 20% (8) | +8 |")
                .contains("| maven | 18% (12) | 15% (6) | -6 |")
                .contains("| city-office | 60 | 6 | 22 | 48 | 33 | 9 |")
                .contains("- **city-office**, asked by a quarter of these vacancies or more and given no points:"
                        + " ci-cd (70%), agile (53%).")
                .contains("- **city-office**, given points and asked by fewer than one in ten: redis.");
        assertThat(markdown.indexOf("## Market"))
                .as("after the intents and before the coverage")
                .isLessThan(markdown.indexOf("## Coverage"));
    }

    @Test
    void saysWhyTheMarketHasNoFiguresAndWritesNoSectionWhenNoneWasAsked() {
        String without = MarkdownReport.render(report(Optional.empty()));
        String unavailable = MarkdownReport.render(
                report(Optional.of(Reports.Market.unavailable("The search engine did not answer."))));

        assertThat(without).doesNotContain("## Market");
        assertThat(unavailable)
                .contains("## Market\n\nThe search engine did not answer.\n")
                .doesNotContain("| Skill |");
    }

    @Test
    void comparesNothingWhereThePeriodsAreTooSmall() {
        Reports.Market market = new Reports.Market(
                "romania-jvm",
                210,
                87,
                LocalDate.parse("2026-10-13"),
                LocalDate.parse("2026-11-11"),
                12,
                9,
                0,
                0,
                3,
                Optional.empty(),
                Optional.empty(),
                List.of(new Reports.MarketSkill("java", 12, 100.0, 9, 100.0, OptionalDouble.empty(), false)),
                List.of(),
                Optional.empty());

        String markdown = MarkdownReport.render(report(Optional.of(market)));

        assertThat(markdown)
                .contains("| Skill | Vacancies | Employers |\n")
                .contains("| java | 100% (12) | 100% (9) |\n")
                .doesNotContain("Against the period before")
                .doesNotContain("noise")
                .doesNotContain("### The profiles against this market");
    }

    @Test
    void saysWhyNothingIsComparedWhileThePeriodBeforeStartsBeforeTheFirstRun() {
        Reports.Market market = new Reports.Market(
                "romania-jvm",
                210,
                87,
                LocalDate.parse("2026-10-18"),
                LocalDate.parse("2026-11-16"),
                58,
                38,
                0,
                0,
                108,
                Optional.of(LocalDate.parse("2026-09-30")),
                Optional.of(LocalDate.parse("2026-11-28")),
                List.of(new Reports.MarketSkill("ci-cd", 44, 75.9, 26, 68.4, OptionalDouble.empty(), false)),
                List.of(),
                Optional.empty());

        String markdown = MarkdownReport.render(report(Optional.of(market)));

        assertThat(markdown)
                .contains("**58** from **38** employers. Gate version 210, dictionary 87.")
                .contains("> Nothing is compared with the period before yet: it starts before the first run, of"
                        + " 30 Sep, and of its first days holds only the vacancies still open then. The comparison"
                        + " returns with the report of 28 Nov.")
                .contains("| ci-cd | 76% (44) | 68% (26) |\n")
                .doesNotContain("108")
                .doesNotContain("Against the period before");
    }

    @Test
    void namesAHostThatWasNotProcessedEvenWhenNoneWas() {
        Report report = new Report(
                Instant.parse("2026-12-21T11:00:00Z"),
                "Run 51.",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new Reports.UnprocessedHost("jobs.example.org", "IllegalStateException: a `<b>` in it")),
                List.of(),
                Optional.empty());

        assertThat(MarkdownReport.render(report))
                .contains("### Pages the copies link to")
                .contains("- `jobs.example.org` — `IllegalStateException: a '<b>' in it`")
                .doesNotContain("| Host |");
    }

    private static Report report(Optional<Reports.Market> market) {
        return new Report(
                Instant.parse("2026-11-11T11:00:00Z"),
                "Run 34.",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                market);
    }
}
