package dev.jobradar.radar.interpretation;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Registers rule set versions: the one writer of radar.rule_set_version, for every kind (ADR-0008). A version is
 * found by its kind and the hash of its canonical content, or created; the full content is stored with it, so
 * history stays explainable after the file has changed or was never committed.
 */
@Component
public final class RuleSets {

    private final JdbcClient jdbc;
    private final Clock clock;

    public RuleSets(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Registration register(RuleSetKind kind, Object rules) {
        Objects.requireNonNull(kind, "kind");
        CanonicalContent content = CanonicalContent.of(rules);
        String insert = """
                INSERT INTO radar.rule_set_version (kind, content_hash, content, registered_at)
                VALUES (:kind, :hash, CAST(:content AS jsonb), :registeredAt)
                ON CONFLICT (kind, content_hash) DO NOTHING
                RETURNING id""";
        String kindValue = kind.name().toLowerCase(Locale.ROOT);
        return jdbc.sql(insert)
                .param("kind", kindValue)
                .param("hash", content.sha256())
                .param("content", content.json())
                .param("registeredAt", OffsetDateTime.now(clock))
                .query(Long.class)
                .optional()
                .map(id -> new Registration(new RuleSetVersionId(id), true))
                .orElseGet(() -> new Registration(existing(kindValue, content.sha256()), false));
    }

    private RuleSetVersionId existing(String kind, String hash) {
        String sql = "SELECT id FROM radar.rule_set_version WHERE kind = :kind AND content_hash = :hash";
        return new RuleSetVersionId(jdbc.sql(sql)
                .param("kind", kind)
                .param("hash", hash)
                .query(Long.class)
                .single());
    }

    /** The version a registration found or created, and whether it was new. */
    public record Registration(RuleSetVersionId version, boolean created) {

        public Registration {
            Objects.requireNonNull(version, "version");
        }
    }
}
