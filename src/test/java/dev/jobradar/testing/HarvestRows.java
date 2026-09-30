package dev.jobradar.testing;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.Host;
import dev.jobradar.harvest.source.SourceId;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Registers sources directly, without the configuration import, so transport tests can name their own hosts. */
public final class HarvestRows {

    private final JdbcClient jdbc;

    public HarvestRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public SourceId source(URI baseUrl) {
        return source(baseUrl, Duration.ZERO, 4);
    }

    public SourceId source(URI baseUrl, Duration delay, int maxConcurrency) {
        String sql = """
                INSERT INTO harvest.source (key, host, base_url, politeness_delay_ms, max_concurrency, state)
                VALUES (:key, :host, :baseUrl, :delay, :concurrency, 'active')
                RETURNING id""";
        return new SourceId(jdbc.sql(sql)
                .param("key", "test:" + UUID.randomUUID())
                .param("host", Host.of(baseUrl).name())
                .param("baseUrl", baseUrl.toString())
                .param("delay", delay.toMillis())
                .param("concurrency", maxConcurrency)
                .query(Long.class)
                .single());
    }

    public RunId run() {
        String sql = """
                INSERT INTO harvest.run (trigger, started_at, status, correlation_id)
                VALUES ('manual', '2026-09-13T12:00:00Z', 'running', gen_random_uuid())
                RETURNING id""";
        return new RunId(jdbc.sql(sql).query(Long.class).single());
    }
}
