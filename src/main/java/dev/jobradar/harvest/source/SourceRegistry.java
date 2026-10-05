package dev.jobradar.harvest.source;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The registry's rows: sources as the configuration declares them, the politeness a host has declared, and the
 * health and robots verdict of each source as the transport records them.
 */
@Component
public class SourceRegistry {

    /** The key prefix of a source registered by following a link to its host. */
    public static final String FOLLOWED = "page:";

    private final JdbcClient jdbc;
    private final Clock clock;

    public SourceRegistry(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Inserts the source or brings its declared columns up to date, by key. An unchanged declaration writes
     * nothing, so importing the same configuration twice leaves every row as it was. Health and the robots
     * verdict are the transport's and are never touched here.
     */
    public SourceRegistration register(SourceDeclaration declaration) {
        String upsert = """
                INSERT INTO harvest.source AS existing (key, host, base_url, politeness_delay_ms, max_concurrency,
                                                        state, candidate_verdict, terms_of_use)
                VALUES (:key, :host, :baseUrl, :delayMs, :maxConcurrency, :state, :verdict, :termsOfUse)
                ON CONFLICT (key) DO UPDATE
                SET host = excluded.host, base_url = excluded.base_url,
                    politeness_delay_ms = excluded.politeness_delay_ms, max_concurrency = excluded.max_concurrency,
                    state = excluded.state, candidate_verdict = excluded.candidate_verdict,
                    terms_of_use = excluded.terms_of_use
                WHERE (existing.host, existing.base_url, existing.politeness_delay_ms, existing.max_concurrency,
                       existing.state, existing.candidate_verdict, existing.terms_of_use)
                      IS DISTINCT FROM
                      (excluded.host, excluded.base_url, excluded.politeness_delay_ms, excluded.max_concurrency,
                       excluded.state, excluded.candidate_verdict, excluded.terms_of_use)
                RETURNING id, xmax = 0 AS inserted""";
        HostPolicy politeness = declaration.politeness();
        Optional<SourceRegistration> written = jdbc.sql(upsert)
                .param("key", declaration.key())
                .param("host", declaration.host().name())
                .param("baseUrl", declaration.baseUrl().toString())
                .param("delayMs", Math.toIntExact(politeness.delay().toMillis()))
                .param("maxConcurrency", politeness.maxConcurrency())
                .param("state", declaration.state().name().toLowerCase(Locale.ROOT))
                .param("verdict", declaration.verdict())
                .param("termsOfUse", declaration.termsOfUse())
                .query((row, n) -> new SourceRegistration(
                        new SourceId(row.getLong("id")),
                        row.getBoolean("inserted")
                                ? SourceRegistration.Change.INSERTED
                                : SourceRegistration.Change.UPDATED))
                .optional();
        return written.orElseGet(() ->
                new SourceRegistration(idOf(declaration.key()).orElseThrow(), SourceRegistration.Change.UNCHANGED));
    }

    /**
     * The source that stands for the host of a page reached by following a link, registered on first use: {@code
     * page:} and the host. Its robots.txt verdict, health and attempts are its own, never those of whatever led to the
     * page. A source of that key already registered is left as it is.
     */
    public SourceId registerFollowed(URI page, HostPolicy politeness) {
        Host host = Host.of(page);
        String key = FOLLOWED + host.name();
        String insert = """
                INSERT INTO harvest.source (key, host, base_url, politeness_delay_ms, max_concurrency, state, origin)
                VALUES (:key, :host, :baseUrl, :delayMs, :maxConcurrency, 'active', 'followed')
                ON CONFLICT (key) DO NOTHING""";
        jdbc.sql(insert)
                .param("key", key)
                .param("host", host.name())
                .param("baseUrl", page.getScheme().toLowerCase(Locale.ROOT) + "://" + host.name() + "/")
                .param("delayMs", Math.toIntExact(politeness.delay().toMillis()))
                .param("maxConcurrency", politeness.maxConcurrency())
                .update();
        return idOf(key).orElseThrow();
    }

    /** The sources registered by following links, by key. */
    public List<SourceId> followed() {
        return jdbc
                .sql("SELECT id FROM harvest.source WHERE origin = 'followed' ORDER BY key")
                .query(Long.class)
                .list()
                .stream()
                .map(SourceId::new)
                .toList();
    }

    /** The source registered under this key, if any. */
    public Optional<SourceId> idOf(String key) {
        return jdbc.sql("SELECT id FROM harvest.source WHERE key = :key")
                .param("key", key)
                .query(Long.class)
                .optional()
                .map(SourceId::new);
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
