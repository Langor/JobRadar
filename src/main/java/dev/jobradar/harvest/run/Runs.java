package dev.jobradar.harvest.run;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Opens and closes runs. A run is an entity, not a transaction (ADR-0006). */
@Component
public class Runs {

    private final JdbcClient jdbc;
    private final Clock clock;

    public Runs(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public RunId start(RunTrigger trigger) {
        String sql = """
                INSERT INTO harvest.run (trigger, started_at, status, correlation_id)
                VALUES (:trigger, :startedAt, 'running', :correlationId)
                RETURNING id""";
        return new RunId(jdbc.sql(sql)
                .param("trigger", trigger.name().toLowerCase(Locale.ROOT))
                .param("startedAt", OffsetDateTime.now(clock))
                .param("correlationId", UUID.randomUUID())
                .query(Long.class)
                .single());
    }

    /**
     * Closes a run with a status derived from its attempts, never from counters kept on the run (ADR-0006). An
     * attempt left without a verdict counts as unsuccessful, so a lost verdict shows instead of hiding.
     */
    public RunStatus finish(RunId run) {
        String tally = """
                SELECT count(*) AS attempts,
                       count(*) FILTER (WHERE outcome IN ('ok_full', 'ok_partial', 'not_modified')) AS succeeded
                FROM harvest.fetch_attempt
                WHERE run_id = :run""";
        RunStatus status = jdbc.sql(tally)
                .param("run", run.value())
                .query((row, n) -> statusOf(row.getLong("attempts"), row.getLong("succeeded")))
                .single();
        String close = """
                UPDATE harvest.run SET status = :status, finished_at = :finishedAt
                WHERE id = :run AND status = 'running'""";
        int closed = jdbc.sql(close)
                .param("status", status.name().toLowerCase(Locale.ROOT))
                .param("finishedAt", OffsetDateTime.now(clock))
                .param("run", run.value())
                .update();
        if (closed != 1) {
            throw new IllegalStateException("Run " + run.value() + " does not exist or is not running");
        }
        return status;
    }

    /**
     * Closes every run still marked running as abandoned, and says how many there were. Only a caller that holds
     * the lock every run is started under may do this: a run left running is then one whose process died, and
     * nobody will ever finish it (ADR-0006).
     */
    public int abandonUnfinished() {
        String sql = """
                UPDATE harvest.run SET status = 'abandoned', finished_at = greatest(:now, started_at)
                WHERE status = 'running'""";
        return jdbc.sql(sql).param("now", OffsetDateTime.now(clock)).update();
    }

    private static RunStatus statusOf(long attempts, long succeeded) {
        if (succeeded == attempts) {
            return RunStatus.COMPLETED;
        }
        return succeeded == 0 ? RunStatus.FAILED : RunStatus.COMPLETED_WITH_ERRORS;
    }
}
