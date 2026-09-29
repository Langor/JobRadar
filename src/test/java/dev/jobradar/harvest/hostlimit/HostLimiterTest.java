package dev.jobradar.harvest.hostlimit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.HostPolicy;
import dev.jobradar.testing.RecordingSleeper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class HostLimiterTest {

    // Time stands still, so every wait the limiter asks for is visible in the sleeper and none is spent.
    private static final Clock NOON = Clock.fixed(Instant.parse("2026-09-13T12:00:00Z"), ZoneOffset.UTC);
    private static final Host BOARDS = new Host("boards.example.org");

    private final RecordingSleeper sleeper = new RecordingSleeper();
    private final HostLimiter limiter = new HostLimiter(NOON, sleeper);

    @Test
    void theDelaySeparatesTheStartsOfRequestsToOneHost() {
        HostPolicy policy = new HostPolicy(Duration.ofSeconds(2), 1);

        for (int i = 0; i < 3; i++) {
            limiter.run(BOARDS, policy, () -> null);
        }

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(4));
    }

    @Test
    void hostsDoNotWaitForEachOther() {
        HostPolicy policy = new HostPolicy(Duration.ofSeconds(2), 1);

        limiter.run(BOARDS, policy, () -> null);
        limiter.run(new Host("careers.example.org"), policy, () -> null);

        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aRetryAfterPostponesEveryRequestToTheHost() {
        HostPolicy policy = new HostPolicy(Duration.ZERO, 1);

        limiter.backOff(BOARDS, Duration.ofSeconds(30));
        limiter.run(BOARDS, policy, () -> null);

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(30));
    }

    @Test
    void noMoreRequestsRunAtOnceThanThePolicyAllows() throws InterruptedException {
        HostPolicy policy = new HostPolicy(Duration.ZERO, 2);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger mostAtOnce = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        List<Thread> requests = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            requests.add(Thread.ofVirtual()
                    .start(() -> limiter.run(BOARDS, policy, () -> {
                        mostAtOnce.accumulateAndGet(running.incrementAndGet(), Math::max);
                        awaitQuietly(release);
                        running.decrementAndGet();
                        return null;
                    })));
        }

        // Give every request the chance to start, then let them all finish.
        Thread.sleep(200);
        int startedBeforeRelease = running.get();
        release.countDown();
        for (Thread request : requests) {
            request.join();
        }

        assertThat(startedBeforeRelease).isEqualTo(2);
        assertThat(mostAtOnce.get()).isEqualTo(2);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
