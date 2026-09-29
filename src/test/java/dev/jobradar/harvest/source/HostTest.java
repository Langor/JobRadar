package dev.jobradar.harvest.source;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class HostTest {

    @Test
    void aHostIsTheLowerCaseNameWithoutTheDefaultPort() {
        assertThat(Host.of(URI.create("https://Careers.Example.org/jobs?page=2")))
                .isEqualTo(new Host("careers.example.org"));
    }

    @Test
    void anExplicitPortIsPartOfTheHost() {
        assertThat(Host.of(URI.create("http://localhost:8089/jobs"))).isEqualTo(new Host("localhost:8089"));
    }

    @Test
    void theStricterOfTwoPoliciesTakesTheLongerDelayAndTheFewerRequests() {
        HostPolicy patient = new HostPolicy(Duration.ofSeconds(5), 4);
        HostPolicy careful = new HostPolicy(Duration.ofSeconds(1), 1);

        assertThat(patient.stricterOf(careful)).isEqualTo(new HostPolicy(Duration.ofSeconds(5), 1));
    }

    @Test
    void aCrawlDelayOnlyEverLengthensTheDelay() {
        HostPolicy policy = new HostPolicy(Duration.ofSeconds(3), 1);

        assertThat(policy.withDelayOfAtLeast(Duration.ofSeconds(1))).isEqualTo(policy);
        assertThat(policy.withDelayOfAtLeast(Duration.ofSeconds(10)).delay()).isEqualTo(Duration.ofSeconds(10));
    }
}
