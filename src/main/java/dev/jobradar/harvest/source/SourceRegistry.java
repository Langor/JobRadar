package dev.jobradar.harvest.source;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The registry's rows as the transport sees them: the politeness a host has declared, and the health and
 * robots verdict of each source. Registering sources belongs to the configuration import.
 */
@Component
public final class SourceRegistry {

    private final JdbcClient jdbc;
    private final Clock clock;

    public SourceRegistry(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The strictest policy among the sources on this host, or empty when no source lives there. */
    public Optional<HostPolicy> declaredPolicy(Host host) {
        String sql = """
                SELECT max(politeness_delay_ms) AS delay_ms, min(max_concurrency) AS concurrency
                FROM harvest.source
                WHERE host = :host""";
        return jdbc.sql(sql)
                .param("host", host.name())
                .query((row, n) -> row.getObject("delay_ms") == null
                        ? Optional.<HostPolicy>empty()
                        : Optional.of(
                                new HostPolicy(Duration.ofMillis(row.getLong("delay_ms")), row.getInt("concurrency"))))
                .single();
    }

    /** The latest robots.txt verdict on the source's own requests; the source's state is not changed by it. */
    public void recordRobotsVerdict(SourceId source, boolean allowed) {
        String sql = """
                UPDATE harvest.source SET robots_state = :state, robots_checked_at = :checkedAt
                WHERE id = :source""";
        requireOneRow(
                source,
                jdbc.sql(sql)
                        .param("state", allowed ? "allowed" : "blocked")
                        .param("checkedAt", OffsetDateTime.now(clock))
                        .param("source", source.value())
                        .update());
    }

    /** Health across runs, one step per attempt, kept in Postgres so it survives a restart (ADR-0019). */
    public void recordAttemptHealth(SourceId source, boolean succeeded) {
        String succeededSql = """
                UPDATE harvest.source SET last_success_at = :at, consecutive_failures = 0
                WHERE id = :source""";
        String failedSql = """
                UPDATE harvest.source SET consecutive_failures = consecutive_failures + 1
                WHERE id = :source""";
        var statement = succeeded ? jdbc.sql(succeededSql).param("at", OffsetDateTime.now(clock)) : jdbc.sql(failedSql);
        requireOneRow(source, statement.param("source", source.value()).update());
    }

    private static void requireOneRow(SourceId source, int updated) {
        if (updated != 1) {
            throw new IllegalArgumentException("No source with id " + source.value());
        }
    }
}
