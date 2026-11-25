package dev.jobradar.radar.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.radar.company.ExtractionKind;
import dev.jobradar.radar.company.Providers;
import dev.jobradar.radar.company.Providers.BoardAt;
import java.net.URI;
import org.junit.jupiter.api.Test;

/** The boards that addresses copies link to belong to, as the configuration would name them (invariant 13). */
class KnownProvidersTest {

    private final KnownProviders providers = new KnownProviders();

    @Test
    void readsTheBoardAnAddressBelongsTo() {
        assertThat(board("https://ing.wd3.myworkdayjobs.com/en-US/ICSGBLCOR/job/Bucharest/Java_REQ-10117860"))
                .isEqualTo(new BoardAt("workday", "ing/ICSGBLCOR"));
        assertThat(board("https://thales.wd3.myworkdayjobs.com/Careers/job/Bucharest/Java-Developer_R0300123"))
                .isEqualTo(new BoardAt("workday", "thales/Careers"));
        assertThat(board("https://job-boards.greenhouse.io/examplecorp/jobs/4001234"))
                .isEqualTo(new BoardAt("greenhouse", "examplecorp"));
        assertThat(board("https://jobs.lever.co/examplecorp/1f2e3d4c-aaaa-bbbb-cccc-1234567890ab"))
                .isEqualTo(new BoardAt("lever", "examplecorp"));
        assertThat(board("https://jobs.smartrecruiters.com/ExampleCorp/744000152374674-java-developer"))
                .isEqualTo(new BoardAt("smartrecruiters", "ExampleCorp"));
        assertThat(board("https://apply.workable.com/examplecorp/j/ABC123/"))
                .isEqualTo(new BoardAt("workable", "examplecorp"));
        assertThat(board("https://examplecorp.teamtailor.com/jobs/123-java-developer"))
                .isEqualTo(new BoardAt("teamtailor", "examplecorp"));
    }

    @Test
    void readsNoBoardFromAnAddressItDoesNotKnow() {
        assertThat(providers.boardAt(URI.create("https://careers.example.org/jobs/42")))
                .isEmpty();
        // A provider's own pages that are not a posting name no board.
        assertThat(providers.boardAt(URI.create("https://www.smartrecruiters.com/about-us/")))
                .isEmpty();
    }

    @Test
    void datesByFirstReadingOnlyAWholeBoardThatStatesNoDates() {
        assertThat(providers.traits(ExtractionKind.ATS_FEED, "joberty")).contains(new Providers.Traits(true, true));
        assertThat(providers.traits(ExtractionKind.ATS_FEED, "greenhouse")).contains(new Providers.Traits(true, false));
        assertThat(providers.traits(ExtractionKind.SITEMAP, null)).contains(new Providers.Traits(true, false));
    }

    private BoardAt board(String address) {
        return providers.boardAt(URI.create(address)).orElseThrow();
    }
}
