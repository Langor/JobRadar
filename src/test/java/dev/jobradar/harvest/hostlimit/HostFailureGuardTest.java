package dev.jobradar.harvest.hostlimit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class HostFailureGuardTest {

    private static final Host BOARDS = new Host("boards.example.org");
    private static final RunId FIRST = new RunId(1);
    private static final RunId SECOND = new RunId(2);

    private final HostFailureGuard guard = new HostFailureGuard(new HostLimitProperties(Duration.ofSeconds(2), 1, 2));

    @Test
    void aHostIsGivenUpAfterTheThresholdOfFailuresInARow() {
        guard.recordFailure(FIRST, BOARDS);
        assertThat(guard.hasGivenUp(FIRST, BOARDS)).isFalse();

        guard.recordFailure(FIRST, BOARDS);
        assertThat(guard.hasGivenUp(FIRST, BOARDS)).isTrue();
    }

    @Test
    void aSuccessInBetweenStartsTheCountAgain() {
        guard.recordFailure(FIRST, BOARDS);
        guard.recordSuccess(FIRST, BOARDS);
        guard.recordFailure(FIRST, BOARDS);

        assertThat(guard.hasGivenUp(FIRST, BOARDS)).isFalse();
    }

    @Test
    void theNextRunTriesTheHostAgain() {
        guard.recordFailure(FIRST, BOARDS);
        guard.recordFailure(FIRST, BOARDS);

        assertThat(guard.hasGivenUp(SECOND, BOARDS)).isFalse();
    }

    @Test
    void otherHostsAreNotGivenUpWithIt() {
        guard.recordFailure(FIRST, BOARDS);
        guard.recordFailure(FIRST, BOARDS);

        assertThat(guard.hasGivenUp(FIRST, new Host("careers.example.org"))).isFalse();
    }
}
