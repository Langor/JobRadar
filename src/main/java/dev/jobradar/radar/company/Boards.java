package dev.jobradar.radar.company;

import dev.jobradar.harvest.source.SourceId;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads boards as adapters and reports need them. The configuration import is what writes them. */
@Component
public class Boards {

    private static final String SELECT = """
            SELECT b.id, b.harvest_source_id, s.key, s.base_url, b.extraction_kind, b.provider, b.slug,
                   b.declares_complete, c.display_name, b.excluded_paths
            FROM radar.board b
            JOIN harvest.source s ON s.id = b.harvest_source_id
            LEFT JOIN radar.company c ON c.id = b.company_id
            """;

    private final JdbcClient jdbc;

    public Boards(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The boards whose source a person declared active: the only ones a run may poll (ADR-0014). */
    public List<Board> active() {
        return jdbc.sql(SELECT + "WHERE s.state = 'active' ORDER BY s.key")
                .query((row, n) -> board(row))
                .list();
    }

    public Optional<Board> find(BoardId id) {
        return jdbc.sql(SELECT + "WHERE b.id = :id")
                .param("id", id.value())
                .query((row, n) -> board(row))
                .optional();
    }

    private static Board board(ResultSet row) throws SQLException {
        return new Board(
                new BoardId(row.getLong("id")),
                new SourceId(row.getLong("harvest_source_id")),
                row.getString("key"),
                URI.create(row.getString("base_url")),
                ExtractionKind.valueOf(row.getString("extraction_kind").toUpperCase(Locale.ROOT)),
                Optional.ofNullable(row.getString("provider")),
                Optional.ofNullable(row.getString("slug")),
                row.getBoolean("declares_complete"),
                Optional.ofNullable(row.getString("display_name")),
                List.of((String[]) row.getArray("excluded_paths").getArray()));
    }
}
