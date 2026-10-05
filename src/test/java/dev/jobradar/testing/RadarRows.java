package dev.jobradar.testing;

import dev.jobradar.harvest.run.AttemptId;
import dev.jobradar.harvest.run.RunId;
import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.radar.company.BoardId;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Locale;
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

    /** A company's board on a source of its own, the company going by the given other names too. */
    public Registered companyBoard(URI address, String company, String... alsoKnownAs) {
        String insertCompany = """
                INSERT INTO radar.company (canonical_key, display_name, normalised_name, state, also_known_as,
                                           created_at)
                VALUES (:key, :name, lower(:name), 'active', :alsoKnownAs, :createdAt)
                RETURNING id""";
        long companyId = jdbc.sql(insertCompany)
                .param("key", company.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-") + "-" + UUID.randomUUID())
                .param("name", company)
                .param("alsoKnownAs", alsoKnownAs)
                .param("createdAt", OffsetDateTime.parse("2026-10-05T09:00:00Z"))
                .query(Long.class)
                .single();
        Registered board = board(address, "feedvendor");
        jdbc.sql("UPDATE radar.board SET company_id = :company WHERE id = :board")
                .param("company", companyId)
                .param("board", board.board().value())
                .update();
        return board;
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
