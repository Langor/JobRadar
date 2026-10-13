package dev.jobradar.radar.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HtmlReportTest {

    @Test
    void rendersTheReportsTablesAndFoldedSections() {
        String markdown = """
                # JobRadar report, 5 Oct 2026

                | # | Score | Vacancy |
                |--:|--:|---|
                | 1 | 46 | [Senior Java Backend Developer](#bom-1) |

                <details><summary>More from the same employers (17)</summary>

                - **Deutsche Bank:** [Java Engineer](https://careers.db.com/job/69563) (31)

                </details>

                <a id="bom-1"></a>
                #### 1. Senior Java Backend Developer · Inetum
                """;

        String page = HtmlReport.render(markdown, "JobRadar 2026-10-05-1400-run-8");

        assertThat(page)
                .startsWith("<!doctype html>")
                .contains("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .contains("<title>JobRadar 2026-10-05-1400-run-8</title>")
                .contains(
                        "<table>",
                        "<td align=\"right\">46</td>",
                        "<a rel=\"nofollow\" href=\"#bom-1\">Senior Java Backend Developer</a>")
                .contains("<details><summary>More from the same employers (17)</summary>", "</details>")
                .contains("<a id=\"bom-1\"></a>")
                .contains("<a rel=\"nofollow\" href=\"https://careers.db.com/job/69563\">Java Engineer</a>");
    }

    @Test
    void linksAnUnreadPageWhoseAddressHasBracketsAndAQuery() {
        String markdown = """
                <details><summary>sitemap:careers.example.org: 1 page(s)</summary>

                | Page | Why | Runs in a row |
                |---|---|--:|
                | [/job/Aachen-Payroll-(wmd)/1371/ ↗](<https://careers.example.org/job/Aachen-Payroll-(wmd)/1371/?locale=en_US>) | the page carries no posting | 9 |

                </details>
                """;

        String page = HtmlReport.render(markdown, "JobRadar");

        assertThat(page)
                .contains("<a rel=\"nofollow\""
                        + " href=\"https://careers.example.org/job/Aachen-Payroll-(wmd)/1371/?locale=en_US\">"
                        + "/job/Aachen-Payroll-(wmd)/1371/ ↗</a>")
                .contains("<td align=\"right\">9</td>");
    }

    @Test
    void showsMarkupABoardWroteAsText() {
        String markdown = """
                | Vacancy |
                |---|
                | [Java <script>alert(1)</script> Developer](javascript:alert(2)) |

                <img src=x onerror=alert(3)>
                """;

        String page = HtmlReport.render(markdown, "JobRadar");

        // Only the report's own tags pass: a title is text, whatever a board put in it.
        assertThat(page)
                .doesNotContain("<script>", "<img", "javascript:")
                .contains("&lt;script&gt;alert(1)&lt;/script&gt;", "&lt;img src=x onerror=alert(3)&gt;");
    }
}
