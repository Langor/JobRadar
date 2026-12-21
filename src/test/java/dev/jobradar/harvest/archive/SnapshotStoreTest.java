package dev.jobradar.harvest.archive;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.source.Host;
import dev.jobradar.testing.DatabaseTest;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Not transactional: the race below is between committed inserts on separate connections, which a test
 * transaction would hide. Each test uses a body no other test writes, so nothing needs cleaning up.
 */
@DatabaseTest
class SnapshotStoreTest {

    private static final Host HOST = Host.of(URI.create("https://careers.example.org/"));

    @Autowired
    private SnapshotStore store;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void readsBackTheBodyExactlyAsStored() {
        byte[] body = uniqueBody();

        SnapshotId id = store.store(body, Optional.of("application/json"), Optional.of("utf-8"), HOST);

        assertThat(store.read(id))
                .isEqualTo(new StoredSnapshot(id, body, Optional.of("application/json"), Optional.of("utf-8")));
    }

    @Test
    void anIdenticalBodyIsStoredOnce() {
        byte[] body = uniqueBody();

        SnapshotId first = store.store(body, Optional.empty(), Optional.empty(), HOST);
        SnapshotId second = store.store(body.clone(), Optional.of("application/json"), Optional.empty(), HOST);

        assertThat(second).isEqualTo(first);
        assertThat(rowsHolding(body)).isEqualTo(1);
    }

    @Test
    void concurrentWritersOfOneBodyAgreeOnOneRow() throws InterruptedException, ExecutionException {
        byte[] body = uniqueBody();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<SnapshotId>> writers = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                writers.add(pool.submit(() -> {
                    start.await();
                    return store.store(body, Optional.empty(), Optional.empty(), HOST);
                }));
            }
            start.countDown();
            List<SnapshotId> ids = new ArrayList<>();
            for (Future<SnapshotId> writer : writers) {
                ids.add(writer.get());
            }

            assertThat(ids).containsOnly(ids.getFirst());
        }
        assertThat(rowsHolding(body)).isEqualTo(1);
    }

    @Test
    void storesAPrunedBodyAgainWhenTheSameBytesArriveAgain() {
        Host site = Host.of(URI.create("https://" + UUID.randomUUID() + ".example.org/"));
        byte[] body = ("<html>" + "<p>this position is closed</p>".repeat(500) + UUID.randomUUID() + "</html>")
                .getBytes(UTF_8);
        SnapshotId first = store.store(body, Optional.of("text/html"), Optional.empty(), site);
        jdbc.sql("UPDATE harvest.snapshot SET body = NULL, pruned_at = created_at WHERE id = :id")
                .param("id", first.value())
                .update();

        SnapshotId again = store.store(body.clone(), Optional.of("text/html"), Optional.empty(), site);

        assertThat(again).isEqualTo(first);
        assertThat(store.read(again).body()).isEqualTo(body);
        assertThat(jdbc.sql("SELECT pruned_at IS NULL FROM harvest.snapshot WHERE id = :id")
                        .param("id", first.value())
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    void leavesAKeptBodyAsItIsWhenTheSameBytesArriveAgain() {
        byte[] body = uniqueBody();
        SnapshotId first = store.store(body, Optional.empty(), Optional.empty(), HOST);
        String before = location(first);

        store.store(body.clone(), Optional.empty(), Optional.empty(), HOST);

        assertThat(location(first)).as("an update would move the row").isEqualTo(before);
    }

    private String location(SnapshotId id) {
        return jdbc.sql("SELECT ctid::text FROM harvest.snapshot WHERE id = :id")
                .param("id", id.value())
                .query(String.class)
                .single();
    }

    private int rowsHolding(byte[] body) {
        return jdbc.sql("SELECT count(*) FROM harvest.snapshot WHERE body = :body")
                .param("body", body)
                .query(Integer.class)
                .single();
    }

    private static byte[] uniqueBody() {
        return ("{\"jobs\":[\"" + UUID.randomUUID() + "\"]}").getBytes(UTF_8);
    }

    @Test
    void compressesPagesOfOneSiteAgainstItsFirstPage() {
        Host site = Host.of(URI.create("https://" + UUID.randomUUID() + ".example.org/"));
        String template = "<html><head><style>" + "body { margin: 0 } ".repeat(4000) + "</style></head><body>";
        byte[] first = (template + "<h1>Senior Java Developer</h1></body></html>").getBytes(UTF_8);
        byte[] second = (template + "<h1>Backend Engineer</h1></body></html>").getBytes(UTF_8);

        SnapshotId firstId = store.store(first, Optional.of("text/html"), Optional.empty(), site);
        SnapshotId secondId = store.store(second, Optional.of("text/html"), Optional.empty(), site);

        assertThat(store.read(secondId).body()).isEqualTo(second);
        assertThat(store.read(firstId).body()).isEqualTo(first);
        int stored = jdbc.sql("SELECT octet_length(body) FROM harvest.snapshot WHERE id = :id")
                .param("id", secondId.value())
                .query(Integer.class)
                .single();
        assertThat(stored)
                .as("a page that differs from the site's first page by its title costs a few bytes (ADR-0003)")
                .isLessThan(second.length / 50);
    }

    @Test
    void refusesABodyThatDoesNotMatchItsHash() {
        Host site = Host.of(URI.create("https://" + UUID.randomUUID() + ".example.org/"));
        byte[] body = ("<html>" + "x".repeat(5000) + UUID.randomUUID() + "</html>").getBytes(UTF_8);
        SnapshotId id = store.store(body, Optional.of("text/html"), Optional.empty(), site);
        jdbc.sql("UPDATE harvest.snapshot SET body_sha256 = :other WHERE id = :id")
                .param("other", (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""))
                .param("id", id.value())
                .update();

        assertThatThrownBy(() -> store.read(id)).hasMessageContaining("does not match its hash");
    }
}
