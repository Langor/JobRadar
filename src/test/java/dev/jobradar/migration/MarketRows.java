package dev.jobradar.migration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Inserts the smallest valid row of each harvest and radar table, so a schema test spells out only the row
 * it is about. Every method returns the new row's id.
 */
public class MarketRows {

    public static final OffsetDateTime NOON = OffsetDateTime.parse("2026-09-13T12:00:00Z");

    private final JdbcClient jdbc;
    private final AtomicInteger sequence = new AtomicInteger();

    public MarketRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long source() {
        int n = sequence.incrementAndGet();
        String sql = """
                INSERT INTO harvest.source (key, host, base_url, politeness_delay_ms, max_concurrency, state)
                VALUES (:key, 'boards.example.org', 'https://boards.example.org/', 1000, 1, 'active')
                RETURNING id""";
        return jdbc.sql(sql).param("key", "test:board-" + n).query(Long.class).single();
    }

    long run() {
        String sql = """
                INSERT INTO harvest.run (trigger, started_at, status, correlation_id)
                VALUES ('manual', :startedAt, 'running', gen_random_uuid())
                RETURNING id""";
        return jdbc.sql(sql).param("startedAt", NOON).query(Long.class).single();
    }

    long fetchAttempt(long run, long source) {
        String sql = """
                INSERT INTO harvest.fetch_attempt (run_id, source_id, url, outcome, completeness)
                VALUES (:run, :source, 'https://boards.example.org/', 'ok_full', 'complete')
                RETURNING id""";
        return jdbc.sql(sql)
                .param("run", run)
                .param("source", source)
                .query(Long.class)
                .single();
    }

    long snapshot() {
        byte[] body = ("{\"jobs\":[" + sequence.incrementAndGet() + "]}").getBytes(StandardCharsets.UTF_8);
        String sql = """
                INSERT INTO harvest.snapshot (body_sha256, body, byte_size, codec, created_at)
                VALUES (:hash, :body, :size, 'identity', :createdAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("hash", sha256(body))
                .param("body", body)
                .param("size", body.length)
                .param("createdAt", NOON)
                .query(Long.class)
                .single();
    }

    public long ruleSet(String kind) {
        String content = "{\"rules\":" + sequence.incrementAndGet() + "}";
        String sql = """
                INSERT INTO radar.rule_set_version (kind, content_hash, content, registered_at)
                VALUES (:kind, :hash, CAST(:content AS jsonb), :registeredAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("kind", kind)
                .param("hash", sha256(content.getBytes(StandardCharsets.UTF_8)))
                .param("content", content)
                .param("registeredAt", NOON)
                .query(Long.class)
                .single();
    }

    long company() {
        String sql = """
                INSERT INTO radar.company (canonical_key, display_name, normalised_name, state, created_at)
                VALUES (:key, 'Example', 'example', 'active', :createdAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("key", "example-" + sequence.incrementAndGet())
                .param("createdAt", NOON)
                .query(Long.class)
                .single();
    }

    long board(long company, long source) {
        String sql = """
                INSERT INTO radar.board (company_id, harvest_source_id, extraction_kind, declares_complete,
                                         discovery_state)
                VALUES (:company, :source, 'schema_org', true, 'confirmed')
                RETURNING id""";
        return jdbc.sql(sql)
                .param("company", company)
                .param("source", source)
                .query(Long.class)
                .single();
    }

    long vacancyGroup() {
        String sql = "INSERT INTO radar.vacancy_group (created_at) VALUES (:createdAt) RETURNING id";
        return jdbc.sql(sql).param("createdAt", NOON).query(Long.class).single();
    }

    long posting(long board, long firstObservedRun) {
        String sql = """
                INSERT INTO radar.posting (board_id, external_id, vacancy_group_id, first_observed_run_id,
                                           last_confirmed_at)
                VALUES (:board, :externalId, :group, :run, :confirmedAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("board", board)
                .param("externalId", "job-" + sequence.incrementAndGet())
                .param("group", vacancyGroup())
                .param("run", firstObservedRun)
                .param("confirmedAt", NOON)
                .query(Long.class)
                .single();
    }

    long content(long posting, long snapshot) {
        String sql = """
                INSERT INTO radar.posting_content (posting_id, fingerprint, snapshot_id, observed_at, title,
                                                   parsed_item)
                VALUES (:posting, :fingerprint, :snapshot, :observedAt, 'Senior Java Developer', '{}')
                RETURNING id""";
        return jdbc.sql(sql)
                .param("posting", posting)
                .param("fingerprint", "fingerprint-" + sequence.incrementAndGet())
                .param("snapshot", snapshot)
                .param("observedAt", NOON)
                .query(Long.class)
                .single();
    }

    long score(long content, long profile, long dictionary) {
        String sql = """
                INSERT INTO radar.score (posting_content_id, profile_version_id, dictionary_version_id,
                                         attributes_version_id, outcome, total, computed_at)
                VALUES (:content, :profile, :dictionary, :attributes, 'scored', 36, :computedAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("content", content)
                .param("profile", profile)
                .param("dictionary", dictionary)
                .param("attributes", ruleSet("attribute_precedence"))
                .param("computedAt", NOON)
                .query(Long.class)
                .single();
    }

    /** A board with one observed posting and one content version, the parent of most radar rows. */
    public Market market() {
        long source = source();
        long run = run();
        long attempt = fetchAttempt(run, source);
        long board = board(company(), source);
        long posting = posting(board, run);
        long content = content(posting, snapshot());
        String observed = """
                INSERT INTO radar.observation (posting_id, fetch_attempt_id, observed_at)
                VALUES (:posting, :attempt, :observedAt)""";
        jdbc.sql(observed)
                .param("posting", posting)
                .param("attempt", attempt)
                .param("observedAt", NOON)
                .update();
        return new Market(run, board, posting, content);
    }

    public record Market(long run, long board, long posting, long content) {}

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        }
    }
}
