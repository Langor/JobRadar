package dev.jobradar.harvest.run;

import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.harvest.source.SourceRegistry;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Attempts, one per source per run. The transport opens one with its first exchange; the adapter closes it
 * with a verdict, because completeness is the adapter's judgement over the whole attempt (ADR-0002).
 */
@Component
public final class FetchAttempts {

    private final JdbcClient jdbc;
    private final SourceRegistry sources;
    private final TransactionTemplate transactions;

    public FetchAttempts(JdbcClient jdbc, SourceRegistry sources, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.sources = sources;
        this.transactions = new TransactionTemplate(transactionManager);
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
     * Records the adapter's verdict and moves the source's health one step. An attempt that never reached the
     * network, such as a skipped one, is created here. The database refuses a completeness that does not fit
     * the outcome (fetch_attempt_completeness_fits_the_outcome, invariant 3).
     */
    public void recordVerdict(RunId run, SourceId source, AttemptOutcome outcome, Optional<Completeness> completeness) {
        String sql = """
                INSERT INTO harvest.fetch_attempt (run_id, source_id, url, outcome, completeness)
                SELECT :run, id, base_url, :outcome, CAST(:completeness AS text)
                FROM harvest.source WHERE id = :source
                ON CONFLICT (run_id, source_id)
                    DO UPDATE SET outcome = excluded.outcome, completeness = excluded.completeness""";
        transactions.executeWithoutResult(status -> {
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
        });
    }

    private static String lowerCase(Enum<?> constant) {
        return constant.name().toLowerCase(Locale.ROOT);
    }
}
