package dev.jobradar.harvest.run;

import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.harvest.source.SourceRegistry;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Attempts, one per source per run. The transport opens one with its first exchange; the adapter closes it
 * with a verdict, because completeness is the adapter's judgement over the whole attempt (ADR-0002).
 */
@Component
public class FetchAttempts {

    private final JdbcClient jdbc;
    private final SourceRegistry sources;

    public FetchAttempts(JdbcClient jdbc, SourceRegistry sources) {
        this.jdbc = jdbc;
        this.sources = sources;
    }

    /** The attempt for this source in this run, created on first use. Safe under concurrent callers. */
    public AttemptId open(RunId run, SourceId source, URI url) {
        String insert = """
                INSERT INTO harvest.fetch_attempt (run_id, source_id, url)
                VALUES (:run, :source, :url)
                ON CONFLICT (run_id, source_id) DO NOTHING""";
        jdbc.sql(insert)
                .param("run", run.value())
                .param("source", source.value())
                .param("url", url.toString())
                .update();
        return find(run, source).orElseThrow();
    }

    public Optional<AttemptId> find(RunId run, SourceId source) {
        return jdbc.sql("SELECT id FROM harvest.fetch_attempt WHERE run_id = :run AND source_id = :source")
                .param("run", run.value())
                .param("source", source.value())
                .query(Long.class)
                .optional()
                .map(AttemptId::new);
    }

    /**
     * Every attempt at this source that archived anything and still has all its bodies, oldest first: what a re-parse
     * from the archive walks when an adapter has changed, so each posting is read again from the last page that
     * described it (ADR-0002). An attempt whose bodies the retention window removed cannot be read again.
     */
    public List<RecordedAttempt> recorded(SourceId source) {
        String sql = """
                SELECT a.id, a.run_id
                FROM harvest.fetch_attempt a
                WHERE a.source_id = :source
                  AND EXISTS (SELECT 1 FROM harvest.fetch_page p WHERE p.fetch_attempt_id = a.id)
                  AND NOT EXISTS (SELECT 1 FROM harvest.fetch_page p JOIN harvest.snapshot s ON s.id = p.snapshot_id
                                  WHERE p.fetch_attempt_id = a.id AND s.body IS NULL)
                ORDER BY a.run_id""";
        return jdbc.sql(sql)
                .param("source", source.value())
                .query((row, n) ->
                        new RecordedAttempt(new AttemptId(row.getLong("id")), new RunId(row.getLong("run_id"))))
                .list();
    }

    /**
     * In how many of the source's latest attempts in a row its listing was cut short, the latest first, looking no
     * further back than {@code attempts}. One truncated listing is a bad day; a source truncated run after run has a
     * listing whose end is not recognised, and then none of its postings can ever be found absent (invariant 3).
     */
    public int truncatedInARow(SourceId source, int attempts) {
        String sql = """
                SELECT COALESCE(a.completeness, '')
                FROM harvest.fetch_attempt a
                WHERE a.source_id = :source
                ORDER BY a.run_id DESC
                LIMIT :attempts""";
        List<String> latest = jdbc.sql(sql)
                .param("source", source.value())
                .param("attempts", attempts)
                .query(String.class)
                .list();
        String truncated = lowerCase(Completeness.PARTIAL_TRUNCATED);
        int row = 0;
        while (row < latest.size() && truncated.equals(latest.get(row))) {
            row++;
        }
        return row;
    }

    /** An attempt and the run it belongs to. */
    public record RecordedAttempt(AttemptId attempt, RunId run) {}

    /**
     * Records the adapter's verdict and, in the same transaction, moves the source's health one step. An attempt
     * that never reached the network, such as a skipped one, is created here. The database refuses a completeness
     * that does not fit the outcome (fetch_attempt_completeness_fits_the_outcome, invariant 3).
     */
    @Transactional
    public void recordVerdict(RunId run, SourceId source, AttemptOutcome outcome, Optional<Completeness> completeness) {
        String sql = """
                INSERT INTO harvest.fetch_attempt (run_id, source_id, url, outcome, completeness)
                SELECT :run, id, base_url, :outcome, CAST(:completeness AS text)
                FROM harvest.source WHERE id = :source
                ON CONFLICT (run_id, source_id)
                    DO UPDATE SET outcome = excluded.outcome, completeness = excluded.completeness""";
        int recorded = jdbc.sql(sql)
                .param("run", run.value())
                .param("source", source.value())
                .param("outcome", lowerCase(outcome))
                .param(
                        "completeness",
                        completeness.map(FetchAttempts::lowerCase).orElse(null))
                .update();
        if (recorded != 1) {
            throw new IllegalArgumentException("No source with id " + source.value());
        }
        switch (outcome.health()) {
            case SUCCEEDED -> sources.recordAttemptHealth(source, true);
            case FAILED -> sources.recordAttemptHealth(source, false);
            case UNCHANGED -> {}
        }
    }

    private static String lowerCase(Enum<?> constant) {
        return constant.name().toLowerCase(Locale.ROOT);
    }
}
