package dev.jobradar.harvest.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.testing.DatabaseTest;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class SourceRegistryTest {

    private static final HostPolicy POLITE = new HostPolicy(Duration.ofSeconds(3), 1);

    @Autowired
    private SourceRegistry registry;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void registersADeclaredSourceWithItsHostAndPoliteness() {
        SourceRegistration registration =
                registry.register(active("sitemap:jobs.example.org", "https://Jobs.Example.org/sitemap.xml"));

        assertThat(registration.change()).isEqualTo(SourceRegistration.Change.INSERTED);
        Map<String, Object> row = rowOf(registration.source());
        assertThat(row)
                .containsEntry("host", "jobs.example.org")
                .containsEntry("base_url", "https://Jobs.Example.org/sitemap.xml")
                .containsEntry("politeness_delay_ms", 3000)
                .containsEntry("max_concurrency", 1)
                .containsEntry("state", "active")
                .containsEntry("robots_state", "unknown");
    }

    @Test
    void registersTheHostOfAFollowedPageOnceAsASourceOfItsOwn() {
        SourceId source = registry.registerFollowed(
                URI.create("https://Careers.Employer.example.org/jobs/42?ref=board"),
                new HostPolicy(Duration.ofSeconds(1), 1));
        String version = rowVersion(source);

        SourceId again = registry.registerFollowed(
                URI.create("https://careers.employer.example.org/jobs/43"), new HostPolicy(Duration.ZERO, 4));

        assertThat(again).isEqualTo(source);
        assertThat(rowVersion(source))
                .as("a host registered before is left as it is")
                .isEqualTo(version);
        assertThat(rowOf(source))
                .containsEntry("key", "page:careers.employer.example.org")
                .containsEntry("host", "careers.employer.example.org")
                .containsEntry("base_url", "https://careers.employer.example.org/")
                .containsEntry("politeness_delay_ms", 1000)
                .containsEntry("state", "active")
                .containsEntry("origin", "followed");
        assertThat(registry.followed()).contains(source);
    }

    @Test
    void writesNothingWhenTheSameDeclarationIsRegisteredAgain() {
        SourceDeclaration declaration =
                active("sitemap:careers.example.org", "https://careers.example.org/sitemap.xml");
        SourceId source = registry.register(declaration).source();
        String version = rowVersion(source);

        SourceRegistration again = registry.register(declaration);

        assertThat(again).isEqualTo(new SourceRegistration(source, SourceRegistration.Change.UNCHANGED));
        // Inside one transaction an update keeps xmin but always moves the row, so ctid tells.
        assertThat(rowVersion(source)).isEqualTo(version);
    }

    @Test
    void bringsTheDeclaredColumnsUpToDateUnderTheSameKey() {
        SourceId source = registry.register(active("feed:boards.example.org", "https://boards.example.org/a"))
                .source();

        SourceRegistration moved = registry.register(new SourceDeclaration(
                "feed:boards.example.org",
                URI.create("https://eu.boards.example.org/a"),
                new HostPolicy(Duration.ofSeconds(5), 1),
                SourceState.CANDIDATE,
                "waits for its adapter",
                "a followed link back"));

        assertThat(moved).isEqualTo(new SourceRegistration(source, SourceRegistration.Change.UPDATED));
        assertThat(rowOf(source))
                .containsEntry("host", "eu.boards.example.org")
                .containsEntry("politeness_delay_ms", 5000)
                .containsEntry("state", "candidate")
                .containsEntry("candidate_verdict", "waits for its adapter")
                .containsEntry("terms_of_use", "a followed link back");
    }

    @Test
    void leavesTheHealthAndRobotsVerdictOfTheTransportAlone() {
        SourceDeclaration declaration = active("feed:health.example.org", "https://health.example.org/");
        SourceId source = registry.register(declaration).source();
        registry.recordRobotsVerdict(source, false);
        registry.recordAttemptHealth(source, false);

        registry.register(new SourceDeclaration(
                declaration.key(),
                declaration.baseUrl(),
                new HostPolicy(Duration.ofSeconds(4), 1),
                SourceState.ACTIVE,
                null,
                null));

        assertThat(rowOf(source)).containsEntry("robots_state", "blocked").containsEntry("consecutive_failures", 1);
    }

    @Test
    void acceptsEveryStateTheRegistryKnows() {
        for (SourceState state : SourceState.values()) {
            String verdict = state == SourceState.CANDIDATE ? "examined, not connected" : null;
            SourceDeclaration declaration = new SourceDeclaration(
                    "state:" + state.name().toLowerCase(Locale.ROOT),
                    URI.create("https://states.example.org/"),
                    POLITE,
                    state,
                    verdict,
                    null);

            assertThat(registry.register(declaration).change())
                    .as(state.name())
                    .isEqualTo(SourceRegistration.Change.INSERTED);
        }
    }

    @Test
    void refusesACandidateThatDoesNotSayWhy() {
        assertThatThrownBy(() -> new SourceDeclaration(
                        "feed:silent.example.org",
                        URI.create("https://silent.example.org/"),
                        POLITE,
                        SourceState.CANDIDATE,
                        " ",
                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must say why");
    }

    @Test
    void refusesAnAddressThatIsNotHttp() {
        assertThatThrownBy(() -> active("feed:ftp.example.org", "ftp://ftp.example.org/jobs"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HTTP or HTTPS");
    }

    private static SourceDeclaration active(String key, String url) {
        return new SourceDeclaration(key, URI.create(url), POLITE, SourceState.ACTIVE, null, null);
    }

    private Map<String, Object> rowOf(SourceId source) {
        return jdbc.sql("SELECT * FROM harvest.source WHERE id = :id")
                .param("id", source.value())
                .query()
                .singleRow();
    }

    private String rowVersion(SourceId source) {
        return jdbc.sql("SELECT ctid::text FROM harvest.source WHERE id = :id")
                .param("id", source.value())
                .query(String.class)
                .single();
    }
}
