package dev.jobradar.harvest.robots;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RobotsRulesTest {

    private static final String TOKEN = "JobRadar";

    @ParameterizedTest
    @CsvSource({
        "/jobs, true",
        "/search-jobs/, false",
        "/search-jobs/results?q=java, false",
        "/search-jobs-archive, false",
        "/search, true"
    })
    void aDisallowMatchesEveryPathItPrefixes(String path, boolean allowed) {
        RobotsRules rules = RobotsRules.parse("User-agent: *\nDisallow: /search-jobs", TOKEN);

        assertThat(rules.allows(address(path))).isEqualTo(allowed);
    }

    @Test
    void theLongestMatchingRuleWins() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Disallow: /jobs/
                Allow: /jobs/bucharest/
                """, TOKEN);

        assertThat(rules.allows(address("/jobs/bucharest/123"))).isTrue();
        assertThat(rules.allows(address("/jobs/cluj/123"))).isFalse();
    }

    @Test
    void anAllowWinsATieOfEqualLength() {
        RobotsRules rules = RobotsRules.parse("User-agent: *\nDisallow: /page\nAllow: /page", TOKEN);

        assertThat(rules.allows(address("/page"))).isTrue();
    }

    @Test
    void aGroupNamingTheAgentReplacesTheGroupForEveryone() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Disallow: /

                User-agent: jobradar
                Disallow: /private
                """, TOKEN);

        assertThat(rules.allows(address("/jobs"))).isTrue();
        assertThat(rules.allows(address("/private/1"))).isFalse();
    }

    @Test
    void groupsNamingTheAgentAreMerged() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: JobRadar
                Disallow: /a

                User-agent: GPTBot
                Disallow: /

                User-agent: JOBRADAR
                Disallow: /b
                """, TOKEN);

        assertThat(rules.allows(address("/a"))).isFalse();
        assertThat(rules.allows(address("/b"))).isFalse();
        assertThat(rules.allows(address("/c"))).isTrue();
    }

    @Test
    void agentLinesInARowShareOneGroup() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: GPTBot
                User-agent: JobRadar
                Disallow: /
                """, TOKEN);

        assertThat(rules.allows(address("/jobs"))).isFalse();
    }

    @Test
    void blockingOtherCrawlersByNameDoesNotBlockThisOne() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: GPTBot
                Disallow: /

                User-agent: ClaudeBot
                Disallow: /
                """, TOKEN);

        assertThat(rules.allows(address("/jobs"))).isTrue();
    }

    @Test
    void aWildcardMatchesAnyRunOfCharactersAndADollarAnchorsTheEnd() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Disallow: /*.pdf$
                Disallow: /*/apply
                """, TOKEN);

        assertThat(rules.allows(address("/files/offer.pdf"))).isFalse();
        assertThat(rules.allows(address("/files/offer.pdf?download=1"))).isTrue();
        assertThat(rules.allows(address("/job/123/apply"))).isFalse();
    }

    @Test
    void theQueryIsPartOfWhatIsMatched() {
        RobotsRules rules = RobotsRules.parse("User-agent: *\nDisallow: /jobs?locale=", TOKEN);

        assertThat(rules.allows(address("/jobs?locale=de_DE"))).isFalse();
        assertThat(rules.allows(address("/jobs"))).isTrue();
    }

    @Test
    void percentEscapesMatchRegardlessOfCase() {
        RobotsRules rules = RobotsRules.parse("User-agent: *\nDisallow: /caf%c3%a9", TOKEN);

        assertThat(rules.allows(address("/caf%C3%A9/menu"))).isFalse();
    }

    @Test
    void anEmptyDisallowAllowsEverything() {
        RobotsRules rules = RobotsRules.parse("User-agent: *\nDisallow:", TOKEN);

        assertThat(rules.allows(address("/anything"))).isTrue();
    }

    @Test
    void commentsAndLinesThatAreNotRulesAreIgnored() {
        RobotsRules rules = RobotsRules.parse("""
                # careers site
                Sitemap: https://careers.example.org/sitemap.xml
                User-agent: * # everyone
                this line means nothing
                Disallow: /applybutton/ # apply flow
                """, TOKEN);

        assertThat(rules.allows(address("/applybutton/1"))).isFalse();
        assertThat(rules.allows(address("/job/1"))).isTrue();
    }

    @Test
    void robotsTxtItselfIsAlwaysAllowed() {
        assertThat(RobotsRules.disallowAll().allows(address("/robots.txt"))).isTrue();
    }

    @Test
    void theCrawlDelayOfTheApplicableGroupIsKept() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Crawl-delay: 1.5

                User-agent: OtherBot
                Crawl-delay: 30
                """, TOKEN);

        assertThat(rules.crawlDelay()).contains(Duration.ofMillis(1500));
    }

    @Test
    void aMalformedCrawlDelayIsIgnored() {
        assertThat(RobotsRules.parse("User-agent: *\nCrawl-delay: soon", TOKEN).crawlDelay())
                .isEmpty();
    }

    private static URI address(String pathAndQuery) {
        return URI.create("https://careers.example.org" + pathAndQuery);
    }
}
