package dev.jobradar.harvest.robots;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.MutableClock;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.unit.DataSize;

/** What each RFC 9309 state means, and how long an answer is trusted. */
@DatabaseTest
@Transactional
class RobotsGateTest {

    private static final URI JOBS = URI.create("https://careers.example.org/jobs/1");
    private static final URI PRIVATE = URI.create("https://careers.example.org/private/1");

    @Autowired
    private JdbcClient jdbc;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-09-13T12:00:00Z"));
    private final ScriptedDownloader downloader = new ScriptedDownloader();

    @Test
    void aFileThatWasReadDecidesByItsRules() {
        downloader.answers(new RobotsDownload.Answered(200, "User-agent: *\nDisallow: /private\n".getBytes(UTF_8)));
        RobotsGate gate = gate(DataSize.ofKilobytes(500));

        assertThat(gate.check(JOBS).allowed()).isTrue();
        assertThat(gate.check(PRIVATE)).isEqualTo(RobotsVerdict.of(false, Optional.empty()));
    }

    @Test
    void aMissingFileAllowsEverything() {
        downloader.answers(new RobotsDownload.Answered(404, new byte[0]));

        assertThat(gate(DataSize.ofKilobytes(500)).check(PRIVATE).allowed()).isTrue();
    }

    @Test
    void aFileThatCannotBeReadDisallowsEverything() {
        downloader.answers(new RobotsDownload.NoAnswer("connection refused"));

        assertThat(gate(DataSize.ofKilobytes(500)).check(JOBS)).isEqualTo(RobotsVerdict.fileUnreadable());
    }

    @Test
    void aServerErrorDisallowsEverything() {
        downloader.answers(new RobotsDownload.Answered(503, new byte[0]));

        assertThat(gate(DataSize.ofKilobytes(500)).check(JOBS)).isEqualTo(RobotsVerdict.fileUnreadable());
    }

    @Test
    void aHostAskingForLessTrafficIsNotAHostWithoutRules() {
        downloader.answers(new RobotsDownload.Answered(429, new byte[0]));

        assertThat(gate(DataSize.ofKilobytes(500)).check(JOBS)).isEqualTo(RobotsVerdict.fileUnreadable());
    }

    @Test
    void aFileIsReadOnceForItsLifetimeAndAgainAfterIt() {
        downloader.answers(
                new RobotsDownload.Answered(200, "User-agent: *\nDisallow: /private\n".getBytes(UTF_8)),
                new RobotsDownload.Answered(200, "User-agent: *\nDisallow: /\n".getBytes(UTF_8)));
        RobotsGate gate = gate(DataSize.ofKilobytes(500));

        gate.check(JOBS);
        clock.advance(Duration.ofHours(23));
        assertThat(gate.check(JOBS).allowed()).isTrue();
        clock.advance(Duration.ofHours(2));
        assertThat(gate.check(JOBS).allowed()).isFalse();

        assertThat(downloader.asked()).hasSize(2);
    }

    @Test
    void aHostThatStopsAnsweringKeepsItsLastFile() {
        downloader.answers(
                new RobotsDownload.Answered(200, "User-agent: *\nDisallow: /private\n".getBytes(UTF_8)),
                new RobotsDownload.NoAnswer("timeout"));
        RobotsGate gate = gate(DataSize.ofKilobytes(500));
        gate.check(JOBS);

        clock.advance(Duration.ofHours(25));

        // RFC 9309 lets an expired copy stand while the file cannot be read, rather than disallowing everything.
        assertThat(gate.check(JOBS).allowed()).isTrue();
        assertThat(gate.check(PRIVATE)).isEqualTo(RobotsVerdict.of(false, Optional.empty()));
    }

    @Test
    void aHostWithoutAFileThatStopsAnsweringStillHasNone() {
        downloader.answers(
                new RobotsDownload.Answered(404, new byte[0]), new RobotsDownload.Answered(503, new byte[0]));
        RobotsGate gate = gate(DataSize.ofKilobytes(500));
        gate.check(JOBS);

        clock.advance(Duration.ofHours(25));

        // Run 21 lost a board this way: its host had answered 404 the day before, and one failed read closed it whole.
        assertThat(gate.check(PRIVATE)).isEqualTo(RobotsVerdict.of(true, Optional.empty()));
    }

    @Test
    void aLastAnswerKeptThroughAFailedReadIsAskedAgainSoon() {
        downloader.answers(
                new RobotsDownload.Answered(404, new byte[0]),
                new RobotsDownload.NoAnswer("timeout"),
                new RobotsDownload.Answered(200, "User-agent: *\nDisallow: /\n".getBytes(UTF_8)));
        RobotsGate gate = gate(DataSize.ofKilobytes(500));
        gate.check(JOBS);
        clock.advance(Duration.ofHours(25));
        gate.check(JOBS);

        clock.advance(Duration.ofMinutes(61));

        assertThat(gate.check(JOBS).allowed()).isFalse();
        assertThat(downloader.asked()).hasSize(3);
    }

    @Test
    void aHostNeverHeardFromStaysClosedThroughAnotherFailedRead() {
        downloader.answers(new RobotsDownload.NoAnswer("timeout"), new RobotsDownload.NoAnswer("timeout"));
        RobotsGate gate = gate(DataSize.ofKilobytes(500));
        gate.check(JOBS);

        clock.advance(Duration.ofMinutes(61));

        assertThat(gate.check(JOBS)).isEqualTo(RobotsVerdict.fileUnreadable());
        assertThat(downloader.asked()).hasSize(2);
    }

    @Test
    void anOversizedFileIsParsedUpToTheLimit() {
        String file = "User-agent: *\nDisallow: /private\n#" + "x".repeat(2_000) + "\nDisallow: /jobs\n";
        downloader.answers(new RobotsDownload.Answered(200, file.getBytes(UTF_8)));

        assertThat(gate(DataSize.ofKilobytes(1)).check(JOBS).allowed()).isTrue();
    }

    @Test
    void robotsTxtItselfIsNeverChecked() {
        RobotsGate gate = gate(DataSize.ofKilobytes(500));

        assertThat(gate.check(URI.create("https://careers.example.org/robots.txt"))
                        .allowed())
                .isTrue();
        assertThat(downloader.asked()).isEmpty();
    }

    @Test
    void theFileIsAskedForAtTheRootOfTheHost() {
        downloader.answers(new RobotsDownload.Answered(404, new byte[0]));

        gate(DataSize.ofKilobytes(500)).check(URI.create("https://careers.example.org:8443/jobs/1?page=2"));

        assertThat(downloader.asked()).containsExactly(URI.create("https://careers.example.org:8443/robots.txt"));
    }

    private RobotsGate gate(DataSize maxSize) {
        return new RobotsGate(
                jdbc, downloader, new RobotsProperties(Duration.ofHours(24), Duration.ofHours(1), maxSize), clock);
    }

    private static final class ScriptedDownloader implements RobotsDownloader {

        private final Deque<RobotsDownload> script = new ArrayDeque<>();
        private final List<URI> asked = new ArrayList<>();

        void answers(RobotsDownload... downloads) {
            script.addAll(List.of(downloads));
        }

        List<URI> asked() {
            return List.copyOf(asked);
        }

        @Override
        public RobotsDownload download(URI robotsFile) {
            asked.add(robotsFile);
            return script.removeFirst();
        }
    }
}
