package dev.jobradar.harvest.archive;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.HostPolicy;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.harvest.source.SourceRegistry;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.HarvestRows;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class ArchiveRetentionTest {

    @Autowired
    private SnapshotStore snapshots;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock clock;

    @Test
    void keepsTheLatestAnswerAndTheRecentPastAndPrunesTheRest() {
        ArchiveRetention retention = new ArchiveRetention(jdbc, clock, Duration.ofDays(30));
        SourceId source = new HarvestRows(jdbc).source(URI.create("https://boards.example.org/"));
        AttemptId attempt = attempt(source);
        OffsetDateTime now = OffsetDateTime.now(clock);
        SnapshotId superseded = store();
        SnapshotId latest = store();
        SnapshotId recent = store();
        page(attempt, 0, "https://boards.example.org/jobs", superseded, now.minusDays(40));
        page(attempt, 1, "https://boards.example.org/jobs", latest, now.minusDays(35));
        page(attempt, 2, "https://boards.example.org/old-page", recent, now.minusDays(5));
        page(attempt, 3, "https://boards.example.org/old-page", store(), now.minusDays(1));

        retention.prune();

        assertThatThrownBy(() -> snapshots.read(superseded)).isInstanceOf(PrunedSnapshot.class);
        assertThat(snapshots.read(latest).body())
                .as("the latest answer to a request stays")
                .isNotEmpty();
        assertThat(snapshots.read(recent).body())
                .as("a body within the window stays")
                .isNotEmpty();
    }

    @Test
    void keepsAPageOfAFollowedHostForTheWindowOnly() {
        ArchiveRetention retention = new ArchiveRetention(jdbc, clock, Duration.ofDays(30));
        SourceRegistry registry = new SourceRegistry(jdbc, clock);
        SourceId followed = registry.registerFollowed(
                URI.create("https://employer-" + UUID.randomUUID() + ".example.org/jobs/42"),
                new HostPolicy(Duration.ofSeconds(1), 1));
        OffsetDateTime now = OffsetDateTime.now(clock);
        SnapshotId latest = store();
        page(attempt(followed), 0, "https://employer.example.org/jobs/42", latest, now.minusDays(35));

        retention.prune();

        // What the page said is in the posting it described; the latest answer would otherwise be kept forever.
        assertThatThrownBy(() -> snapshots.read(latest)).isInstanceOf(PrunedSnapshot.class);
    }

    @Test
    void compressesAnArchiveWrittenBeforeCompression() {
        SourceId source = new HarvestRows(jdbc).source(URI.create("https://legacy.example.org/"));
        byte[] body =
                ("<html>" + "<p>the same template</p>".repeat(500) + UUID.randomUUID() + "</html>").getBytes(UTF_8);
        long id = jdbc.sql("""
                        INSERT INTO harvest.snapshot (body_sha256, body, byte_size, content_type, codec, created_at)
                        VALUES (:hash, :body, :size, 'text/html', 'identity', :createdAt)
                        RETURNING id""")
                .param("hash", sha256(body))
                .param("body", body)
                .param("size", body.length)
                .param("createdAt", OffsetDateTime.now(clock))
                .query(Long.class)
                .single();
        page(attempt(source), 0, "https://legacy.example.org/job/1", new SnapshotId(id), OffsetDateTime.now(clock));

        Optional<SnapshotId> last = Optional.empty();
        for (Optional<SnapshotId> batch = snapshots.compactBatch(Optional.empty(), 100);
                batch.isPresent();
                batch = snapshots.compactBatch(batch, 100)) {
            last = batch;
        }

        assertThat(last).isPresent();
        assertThat(jdbc.sql("SELECT codec FROM harvest.snapshot WHERE id = :id")
                        .param("id", id)
                        .query(String.class)
                        .single())
                .isEqualTo("zstd");
        assertThat(snapshots.read(new SnapshotId(id)).body()).isEqualTo(body);
    }

    private SnapshotId store() {
        byte[] body = UUID.randomUUID().toString().getBytes(UTF_8);
        return snapshots.store(
                body, Optional.empty(), Optional.empty(), Host.of(URI.create("https://boards.example.org/")));
    }

    private AttemptId attempt(SourceId source) {
        long run = new HarvestRows(jdbc).run().value();
        return new AttemptId(jdbc.sql("""
                        INSERT INTO harvest.fetch_attempt (run_id, source_id, url)
                        VALUES (:run, :source, 'https://boards.example.org/')
                        RETURNING id""")
                .param("run", run)
                .param("source", source.value())
                .query(Long.class)
                .single());
    }

    private void page(AttemptId attempt, int number, String url, SnapshotId snapshot, OffsetDateTime received) {
        String sql = """
                INSERT INTO harvest.fetch_page (fetch_attempt_id, page_no, snapshot_id, url, method, http_status,
                                                response_headers, requested_at, received_at)
                VALUES (:attempt, :number, :snapshot, :url, 'GET', 200, '{}', :received, :received)""";
        jdbc.sql(sql)
                .param("attempt", attempt.value())
                .param("number", number)
                .param("snapshot", snapshot.value())
                .param("url", url)
                .param("received", received)
                .update();
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
