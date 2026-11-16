package dev.jobradar.radar.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

/** Where a marked-up posting's text is read from (ADR-0021 addendum of 2026-11-16), from pages of the archive. */
class JobPostingMarkupTest {

    private static final String PAGE = "https://careers.example.org/jobs/1";

    @Test
    void aPageThatHoldsItsTextWholeIsReadFromThere() {
        // The markup's description is the employer's introduction, and its other properties hold the job with the
        // tags taken out: "frameworksNode.js" is no skill. The page's own element holds it as it was written.
        String description = description(fixture("sitemap/text-apart-posting.html"));

        assertThat(description)
                .contains("- Node.js, Python, REST APIs, GraphQL, and modern integration patterns")
                .contains("- Build scalable frontend and backend applications")
                .doesNotContain("frameworksNode.js")
                .doesNotContain("You might be surprised")
                .doesNotContain("line-height");
    }

    @Test
    void textUnderOtherPropertiesFollowsTheDescriptionOnce() {
        String job = "Your profile: five years of Java and Spring Boot. Your tasks: build the payment services.";
        String description = description(page("""
                {"@type": "JobPosting", "title": "Developer",
                 "description": "We are a bank with a long history.",
                 "responsibilities": "Your tasks: build the payment services.",
                 "qualifications": "JOB",
                 "skills": "<p>JOB</p>",
                 "educationRequirements": "JOB",
                 "experienceRequirements": "1 - 5 ani experientaJOB"}
                """.replace("JOB", job)));

        // The responsibilities stand inside the qualifications and give way to them; the skills repeat them in other
        // markup; a requirement of experience is the site's label before the same text and is not read at all.
        assertThat(description)
                .isEqualTo("We are a bank with a long history.\n\n" + job)
                .doesNotContain("ani experienta");
    }

    @Test
    void skillsListedApartFollowTheDescription() {
        String description = description(page("""
                {"@type": "JobPosting", "title": "Developer",
                 "description": "<p>You will build data pipelines.</p>",
                 "skills": ["Java", "Apache Beam", "Terraform"]}
                """));

        assertThat(description).isEqualTo("You will build data pipelines.\n\nJava, Apache Beam, Terraform");
    }

    @Test
    void aPropertyInsideTheDescriptionAddsNothing() {
        // One ATS marks the responsibilities and the qualifications up inside the description that holds them.
        Document page = fixture("smartrecruiters/posting.html");

        assertThat(description(page)).isEqualTo(Html.text(page.selectFirst("[itemprop=description]")));
    }

    @Test
    void anAddressEscapedAsHtmlIsReadAsTheAddressItStandsFor() {
        Document page = page("""
                {"@type": "JobPosting", "title": "Java Developer", "description": "Spring.",
                 "url": "https://jobs.example.org/jobdetails.asp?jo_num=45602&amp;apply=yes&amp;country=Romania"}
                """);

        assertThat(JobPostingMarkup.read(page).orElseThrow().draft().url())
                .hasValueSatisfying(address -> assertThat(address.toString())
                        .isEqualTo("https://jobs.example.org/jobdetails.asp?jo_num=45602&apply=yes&country=Romania"));
    }

    private static String description(Document page) {
        return JobPostingMarkup.read(page).orElseThrow().draft().description().orElseThrow();
    }

    private static Document page(String jsonLd) {
        return Jsoup.parse(
                "<html><head><script type=\"application/ld+json\">" + jsonLd + "</script></head><body></body></html>",
                PAGE);
    }

    private static Document fixture(String path) {
        return Jsoup.parse(new String(Archived.fixture(path), StandardCharsets.UTF_8), PAGE);
    }
}
