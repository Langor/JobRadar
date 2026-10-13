package dev.jobradar.radar.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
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
                List.of(new Report.Proposal(
                        "workday", "ing/ICSGBLCOR", 18, "https://ing.wd3.myworkdayjobs.com/ICSGBLCOR/job/x_REQ-1")));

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
}
