package dev.jobradar.harvest.fetch;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.archive.SnapshotId;
import dev.jobradar.harvest.archive.SnapshotStore;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.HarvestRows;
import java.net.URI;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class ExchangeLogTest {

    @Autowired
    private ExchangeLog log;

    @Autowired
    private SnapshotStore snapshots;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Clock clock;

    @Test
    void offersNoValidatorsForABodyThatWasPruned() {
        HarvestRows rows = new HarvestRows(jdbc);
        URI page = URI.create("https://pruned.example.org/job/1");
        SourceId source = rows.source(page);
        SnapshotId snapshot = snapshots.store(
                UUID.randomUUID().toString().getBytes(UTF_8), Optional.empty(), Optional.empty(), Host.of(page));
        archive(rows, source, page, snapshot);
        assertThat(log.validatorsFor(source, HttpMethod.GET, page, new byte[0]).etag())
                .contains("\"v1\"");

        jdbc.sql("UPDATE harvest.snapshot SET body = NULL, pruned_at = :now WHERE id = :id")
                .param("now", OffsetDateTime.now(clock))
                .param("id", snapshot.value())
                .update();

        // A 304 would point at a body that is gone and cannot be fetched back: the request has to go unconditional.
        assertThat(log.validatorsFor(source, HttpMethod.GET, page, new byte[0]))
                .isEqualTo(ConditionalValidators.none());
    }

    private void archive(HarvestRows rows, SourceId source, URI page, SnapshotId snapshot) {
        long attempt = jdbc.sql("""
                        INSERT INTO harvest.fetch_attempt (run_id, source_id, url)
                        VALUES (:run, :source, :url)
                        RETURNING id""")
                .param("run", rows.run().value())
                .param("source", source.value())
                .param("url", page.toString())
                .query(Long.class)
                .single();
        String sql = """
                INSERT INTO harvest.fetch_page (fetch_attempt_id, page_no, snapshot_id, url, method, http_status,
                                                response_headers, requested_at, received_at)
                VALUES (:attempt, 0, :snapshot, :url, 'GET', 200, CAST(:headers AS jsonb), :now, :now)""";
        jdbc.sql(sql)
                .param("attempt", attempt)
                .param("snapshot", snapshot.value())
                .param("url", page.toString())
                .param("headers", "{\"etag\": [\"\\\"v1\\\"\"]}")
                .param("now", OffsetDateTime.now(clock))
                .update();
    }
}
