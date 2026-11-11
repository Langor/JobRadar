package dev.jobradar.radar.search;

import dev.jobradar.harvest.run.RunId;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * How far the search index has followed the runs. The watermark is a run, never a time: boards commit side by side,
 * and a time would pass over a row committed after it (invariant 10, ADR-0007). It moves only after a pass that
 * wrote the index whole, so an engine that was down leaves it where it was and the lag is the runs closed since.
 */
@Component
public class ProjectionState {

    private static final String SEARCH_INDEX = "search_index";

    private final JdbcClient jdbc;
    private final Clock clock;

    public ProjectionState(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Records that the index holds everything up to the latest run that closed; nothing to record before any did. */
    @Transactional
    public Optional<RunId> indexedToTheLatestRun() {
        Optional<RunId> latest = latestClosedRun();
        if (latest.isEmpty()) {
            return latest;
        }
        String sql = """
                INSERT INTO radar.projection_state (name, last_indexed_run_id, updated_at)
                VALUES (:name, :run, :now)
                ON CONFLICT (name) DO UPDATE
                    SET last_indexed_run_id = excluded.last_indexed_run_id, updated_at = excluded.updated_at""";
        jdbc.sql(sql)
                .param("name", SEARCH_INDEX)
                .param("run", latest.get().value())
                .param("now", OffsetDateTime.now(clock))
                .update();
        return latest;
    }

    /** How many runs have closed since the one the index last followed: zero when it is current. */
    public int runsBehind() {
        String sql = """
                SELECT count(*) FROM harvest.run r
                WHERE r.status IN ('completed', 'completed_with_errors')
                  AND r.id > COALESCE(
                          (SELECT last_indexed_run_id FROM radar.projection_state WHERE name = :name), 0)""";
        return jdbc.sql(sql).param("name", SEARCH_INDEX).query(Integer.class).single();
    }

    private Optional<RunId> latestClosedRun() {
        String sql = """
                SELECT id FROM harvest.run
                WHERE status IN ('completed', 'completed_with_errors')
                ORDER BY id DESC LIMIT 1""";
        return jdbc.sql(sql).query(Long.class).optional().map(RunId::new);
    }
}
