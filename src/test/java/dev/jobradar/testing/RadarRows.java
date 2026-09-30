package dev.jobradar.testing;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.radar.company.BoardId;
import java.net.URI;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Boards and attempts registered directly, without the configuration import, for tests of what happens to the
 * postings a board shows.
 */
public class RadarRows {

    private final JdbcClient jdbc;
    private final HarvestRows harvest;

    public RadarRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.harvest = new HarvestRows(jdbc);
    }

    /** A board of many employers on a source of its own, read through the given provider. */
    public Registered board(URI address, String provider) {
        SourceId source = harvest.source(address);
        String sql = """
                INSERT INTO radar.board (harvest_source_id, extraction_kind, provider, slug, declares_complete,
                                         discovery_state)
                VALUES (:source, 'ats_feed', :provider, :slug, true, 'confirmed')
                RETURNING id""";
        long id = jdbc.sql(sql)
                .param("source", source.value())
                .param("provider", provider)
                .param("slug", "test-" + UUID.randomUUID())
                .query(Long.class)
                .single();
        return new Registered(new BoardId(id), source);
    }

    public RunId run() {
        return harvest.run();
    }

    public AttemptId attempt(RunId run, SourceId source) {
        String sql = """
                INSERT INTO harvest.fetch_attempt (run_id, source_id, url)
                VALUES (:run, :source, 'https://boards.example.org/')
                RETURNING id""";
        return new AttemptId(jdbc.sql(sql)
                .param("run", run.value())
                .param("source", source.value())
                .query(Long.class)
                .single());
    }

    /** A board and its harvest source. */
    public record Registered(BoardId board, SourceId source) {}
}
