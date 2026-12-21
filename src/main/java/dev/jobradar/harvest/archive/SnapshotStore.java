package dev.jobradar.harvest.archive;

import com.github.luben.zstd.Zstd;
import dev.jobradar.harvest.source.Host;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The content-addressed archive (ADR-0003). Identical bodies share one row, which is what makes an unchanged board
 * cost a reference rather than another copy; and a body is stored compressed against a dictionary of its host,
 * because the pages of one career site are mostly the same template (ADR-0003 addendum of 2026-10-01). What a read
 * gives back is exactly what was received, checked against its hash.
 */
@Component
public class SnapshotStore {

    // Measured on posting pages of three sites: level 9 packs them 89 times, at 60 MB/s; 19 gains 12 % more at 8 MB/s.
    private static final int LEVEL = 9;
    // Below this a body is a small JSON answer or a redirect page, and compressing it saves nothing worth a lookup.
    private static final int SMALLEST_COMPRESSED = 2048;
    // A body that packs worse than this against its host's dictionary shows the template has changed: it becomes the
    // next dictionary, at most once a day per host and media type.
    private static final int WORST_RATIO = 4;
    private static final int LARGE = 64 * 1024;
    private static final Duration DICTIONARY_LIFETIME = Duration.ofDays(1);
    private static final int CACHED_DICTIONARIES = 32;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Map<String, Dictionary> latest = lru();
    private final Map<Long, byte[]> byId = lru();

    public SnapshotStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Stores a body, or finds the row that already holds it. A row whose body was pruned takes the bytes back: they
     * are what the page that has just arrived must be read from. One upsert followed by a re-read, never
     * check-then-insert: two sources can return identical bytes at the same moment (ADR-0006). A concurrent insert
     * of the same body makes the conflicting insert wait for it, so the re-read sees it.
     *
     * @param host the host that served the body, whose dictionary it is compressed against
     */
    public SnapshotId store(byte[] body, Optional<String> contentType, Optional<String> declaredCharset, Host host) {
        String hash = sha256(body);
        Packed packed = pack(body, host, contentType.orElse("application/octet-stream"));
        String insert = """
                INSERT INTO harvest.snapshot (body_sha256, body, byte_size, content_type, declared_charset, codec,
                                              dictionary_id, created_at)
                VALUES (:hash, :body, :size, :contentType, :charset, :codec, :dictionary, :createdAt)
                ON CONFLICT (body_sha256) DO UPDATE
                SET body = excluded.body, codec = excluded.codec, dictionary_id = excluded.dictionary_id,
                    pruned_at = NULL
                WHERE harvest.snapshot.body IS NULL
                RETURNING id""";
        Optional<Long> inserted = jdbc.sql(insert)
                .param("hash", hash)
                .param("body", packed.bytes())
                .param("size", body.length)
                .param("contentType", contentType.orElse(null))
                .param("charset", declaredCharset.orElse(null))
                .param("codec", packed.codec())
                .param("dictionary", packed.dictionary().orElse(null))
                .param("createdAt", OffsetDateTime.now(clock))
                .query(Long.class)
                .optional();
        long id = inserted.orElseGet(() -> jdbc.sql("SELECT id FROM harvest.snapshot WHERE body_sha256 = :hash")
                .param("hash", hash)
                .query(Long.class)
                .single());
        return new SnapshotId(id);
    }

    /** The body exactly as received; a pruned body is gone, and says so rather than reading as empty. */
    public StoredSnapshot read(SnapshotId id) {
        String sql = """
                SELECT body, byte_size, body_sha256, codec, dictionary_id, content_type, declared_charset
                FROM harvest.snapshot WHERE id = :id""";
        // The row is read first and unpacked after its connection is back in the pool: loading a dictionary inside
        // the row mapper held one connection while asking for another, and boards parsing side by side starved the
        // pool that way.
        Stored row = jdbc.sql(sql)
                .param("id", id.value())
                .query((result, n) -> {
                    long dictionary = result.getLong("dictionary_id");
                    Optional<Long> dictionaryId = result.wasNull() ? Optional.empty() : Optional.of(dictionary);
                    return new Stored(
                            Optional.ofNullable(result.getBytes("body")),
                            result.getInt("byte_size"),
                            result.getString("body_sha256"),
                            result.getString("codec"),
                            dictionaryId,
                            Optional.ofNullable(result.getString("content_type")),
                            Optional.ofNullable(result.getString("declared_charset")));
                })
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("No snapshot with id " + id.value()));
        byte[] stored = row.body().orElseThrow(() -> new PrunedSnapshot(id));
        byte[] body = unpack(stored, row.codec(), row.dictionary(), row.size());
        if (!sha256(body).equals(row.sha256())) {
            throw new IllegalStateException("Snapshot " + id.value() + " does not match its hash");
        }
        return new StoredSnapshot(id, body, row.contentType(), row.charset());
    }

    private record Stored(
            Optional<byte[]> body,
            int size,
            String sha256,
            String codec,
            Optional<Long> dictionary,
            Optional<String> contentType,
            Optional<String> charset) {}

    /**
     * Compresses a batch of bodies still stored as received, those after the given snapshot or from the first, and
     * returns the last it looked at: how an archive written before compression existed is brought under it, a
     * transaction per batch. A body that does not compress stays as it is, and the cursor moves past it.
     */
    @Transactional
    public Optional<SnapshotId> compactBatch(Optional<SnapshotId> after, int size) {
        String sql = """
                SELECT s.id, s.content_type, p.url
                FROM harvest.snapshot s
                JOIN LATERAL (SELECT url FROM harvest.fetch_page WHERE snapshot_id = s.id LIMIT 1) p ON true
                WHERE s.id > :after AND s.codec = 'identity' AND s.body IS NOT NULL AND s.byte_size >= :smallest
                ORDER BY s.id
                LIMIT :size""";
        List<Candidate> candidates = jdbc.sql(sql)
                .param("after", after.map(SnapshotId::value).orElse(0L))
                .param("smallest", SMALLEST_COMPRESSED)
                .param("size", size)
                .query((row, n) -> new Candidate(
                        new SnapshotId(row.getLong("id")),
                        Optional.ofNullable(row.getString("content_type")),
                        Host.of(URI.create(row.getString("url")))))
                .list();
        String update =
                "UPDATE harvest.snapshot SET body = :body, codec = :codec, dictionary_id = :dictionary WHERE id = :id";
        for (Candidate candidate : candidates) {
            byte[] body = read(candidate.id()).body();
            Packed packed = pack(body, candidate.host(), candidate.contentType().orElse("application/octet-stream"));
            jdbc.sql(update)
                    .param("body", packed.bytes())
                    .param("codec", packed.codec())
                    .param("dictionary", packed.dictionary().orElse(null))
                    .param("id", candidate.id().value())
                    .update();
        }
        return candidates.isEmpty()
                ? Optional.empty()
                : Optional.of(candidates.getLast().id());
    }

    private record Candidate(SnapshotId id, Optional<String> contentType, Host host) {}

    private Packed pack(byte[] body, Host host, String mediaType) {
        if (body.length < SMALLEST_COMPRESSED) {
            return Packed.identity(body);
        }
        Dictionary dictionary = dictionaryFor(host, mediaType).orElseGet(() -> newDictionary(host, mediaType, body));
        byte[] packed = Zstd.compressUsingDict(body, dictionary.bytes(), LEVEL);
        if (body.length > LARGE
                && packed.length > body.length / WORST_RATIO
                && dictionary.createdAt().isBefore(clock.instant().minus(DICTIONARY_LIFETIME))) {
            dictionary = newDictionary(host, mediaType, body);
            packed = Zstd.compressUsingDict(body, dictionary.bytes(), LEVEL);
        }
        return packed.length < body.length
                ? new Packed(packed, "zstd", Optional.of(dictionary.id()))
                : Packed.identity(body);
    }

    private byte[] unpack(byte[] stored, String codec, Optional<Long> dictionary, int size) {
        return switch (codec) {
            case "identity" -> stored;
            case "zstd" ->
                dictionary.isPresent()
                        ? Zstd.decompress(stored, dictionaryBytes(dictionary.get()), size)
                        : Zstd.decompress(stored, size);
            default -> throw new IllegalStateException("Unknown codec " + codec);
        };
    }

    private Optional<Dictionary> dictionaryFor(Host host, String mediaType) {
        String key = host.name() + " " + mediaType;
        synchronized (latest) {
            Dictionary cached = latest.get(key);
            if (cached != null) {
                return Optional.of(cached);
            }
        }
        String sql = """
                SELECT id, body, created_at FROM harvest.snapshot_dictionary
                WHERE host = :host AND media_type = :mediaType
                ORDER BY id DESC
                LIMIT 1""";
        Optional<Dictionary> found = jdbc.sql(sql)
                .param("host", host.name())
                .param("mediaType", mediaType)
                .query((row, n) -> new Dictionary(
                        row.getLong("id"),
                        row.getBytes("body"),
                        row.getObject("created_at", OffsetDateTime.class).toInstant()))
                .optional();
        found.ifPresent(dictionary -> remember(key, dictionary));
        return found;
    }

    // The first body of a host becomes the dictionary its later bodies are compressed against.
    private Dictionary newDictionary(Host host, String mediaType, byte[] body) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        String sql = """
                INSERT INTO harvest.snapshot_dictionary (host, media_type, body, created_at)
                VALUES (:host, :mediaType, :body, :createdAt)
                RETURNING id""";
        long id = jdbc.sql(sql)
                .param("host", host.name())
                .param("mediaType", mediaType)
                .param("body", body)
                .param("createdAt", now)
                .query(Long.class)
                .single();
        Dictionary dictionary = new Dictionary(id, body.clone(), now.toInstant());
        remember(host.name() + " " + mediaType, dictionary);
        return dictionary;
    }

    private void remember(String key, Dictionary dictionary) {
        synchronized (latest) {
            latest.put(key, dictionary);
        }
        synchronized (byId) {
            byId.put(dictionary.id(), dictionary.bytes());
        }
    }

    private byte[] dictionaryBytes(long id) {
        synchronized (byId) {
            byte[] cached = byId.get(id);
            if (cached != null) {
                return cached;
            }
        }
        byte[] bytes = jdbc.sql("SELECT body FROM harvest.snapshot_dictionary WHERE id = :id")
                .param("id", id)
                .query(byte[].class)
                .single();
        synchronized (byId) {
            byId.put(id, bytes);
        }
        return bytes;
    }

    private static <K, V> Map<K, V> lru() {
        return new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > CACHED_DICTIONARIES;
            }
        };
    }

    private record Dictionary(long id, byte[] bytes, Instant createdAt) {

        // A record compares arrays by reference; dictionaries are compared by id.
        @Override
        public boolean equals(Object other) {
            return other instanceof Dictionary that && id == that.id;
        }

        @Override
        public int hashCode() {
            return Long.hashCode(id);
        }

        @Override
        public String toString() {
            return "Dictionary[" + id + ", " + bytes.length + " bytes]";
        }
    }

    private record Packed(byte[] bytes, String codec, Optional<Long> dictionary) {

        static Packed identity(byte[] body) {
            return new Packed(body, "identity", Optional.empty());
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Packed that
                    && Arrays.equals(bytes, that.bytes)
                    && codec.equals(that.codec)
                    && dictionary.equals(that.dictionary);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(bytes) * 31 + codec.hashCode();
        }

        @Override
        public String toString() {
            return "Packed[" + bytes.length + " bytes, " + codec + "]";
        }
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform provides SHA-256", e);
        }
    }
}
