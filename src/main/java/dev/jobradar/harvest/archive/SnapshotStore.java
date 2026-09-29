package dev.jobradar.harvest.archive;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The content-addressed archive (ADR-0003). Identical bodies share one row, which is what makes an unchanged
 * board cost a reference rather than another copy.
 */
@Component
public final class SnapshotStore {

    private final JdbcClient jdbc;
    private final Clock clock;

    public SnapshotStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Stores a body, or finds the row that already holds it. Insert-ignoring-conflict followed by a re-read,
     * never check-then-insert: two sources can return identical bytes at the same moment (ADR-0006). A
     * concurrent insert of the same body makes the conflicting insert wait for it, so the re-read sees it.
     */
    public SnapshotId store(byte[] body, Optional<String> contentType, Optional<String> declaredCharset) {
        String hash = sha256(body);
        String insert = """
                INSERT INTO harvest.snapshot (body_sha256, body, byte_size, content_type, declared_charset, created_at)
                VALUES (:hash, :body, :size, :contentType, :charset, :createdAt)
                ON CONFLICT (body_sha256) DO NOTHING
                RETURNING id""";
        Optional<Long> inserted = jdbc.sql(insert)
                .param("hash", hash)
                .param("body", body)
                .param("size", body.length)
                .param("contentType", contentType.orElse(null))
                .param("charset", declaredCharset.orElse(null))
                .param("createdAt", OffsetDateTime.now(clock))
                .query(Long.class)
                .optional();
        long id = inserted.orElseGet(() -> jdbc.sql("SELECT id FROM harvest.snapshot WHERE body_sha256 = :hash")
                .param("hash", hash)
                .query(Long.class)
                .single());
        return new SnapshotId(id);
    }

    public StoredSnapshot read(SnapshotId id) {
        String sql = "SELECT body, content_type, declared_charset FROM harvest.snapshot WHERE id = :id";
        return jdbc.sql(sql)
                .param("id", id.value())
                .query((row, n) -> new StoredSnapshot(
                        id,
                        row.getBytes("body"),
                        Optional.ofNullable(row.getString("content_type")),
                        Optional.ofNullable(row.getString("declared_charset"))))
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("No snapshot with id " + id.value()));
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform provides SHA-256", e);
        }
    }
}
