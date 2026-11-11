package dev.jobradar.harvest.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.HarvestRows;
import java.net.URI;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class FetchAttemptsTest {

    private static final URI BOARD = URI.create("https://boards.example.org");

    @Autowired
    private FetchAttempts attempts;

    @Autowired
    private JdbcClient jdbc;

    private SourceId source;
    private RunId run;

    @BeforeEach
    void rows() {
        HarvestRows rows = new HarvestRows(jdbc);
        source = rows.source(BOARD);
        run = rows.run();
    }

    @Test
    void anAttemptIsOpenedOncePerSourceAndRun() {
        AttemptId first = attempts.open(run, source, BOARD.resolve("/jobs?page=1"));
        AttemptId second = attempts.open(run, source, BOARD.resolve("/jobs?page=2"));

        assertThat(second).isEqualTo(first);
        assertThat(attempts.find(run, source)).contains(first);
    }

    @Test
    void aVerdictOnASourceThatWasNeverFetchedCreatesItsAttempt() {
        attempts.recordVerdict(run, source, AttemptOutcome.SKIPPED, Optional.empty());

        assertThat(column("outcome")).isEqualTo("skipped");
        assertThat(column("url")).isEqualTo(BOARD.toString());
    }

    @Test
    void aFullListingIsRecordedAsComplete() {
        attempts.open(run, source, BOARD);

        attempts.recordVerdict(run, source, AttemptOutcome.OK_FULL, Optional.of(Completeness.COMPLETE));

        assertThat(column("outcome") + " " + column("completeness")).isEqualTo("ok_full complete");
    }

    @Test
    void aFullListingThatIsNotCompleteIsRefused() {
        // Invariant 3, held by the database whatever the adapter believes.
        assertThatThrownBy(() -> attempts.recordVerdict(
                        run, source, AttemptOutcome.OK_FULL, Optional.of(Completeness.PARTIAL_TRUNCATED)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fetch_attempt_completeness_fits_the_outcome");
    }

    @Test
    void aSuccessfulAttemptClearsTheSourcesFailures() {
        jdbc.sql("UPDATE harvest.source SET consecutive_failures = 4 WHERE id = :id")
                .param("id", source.value())
                .update();

        attempts.recordVerdict(run, source, AttemptOutcome.NOT_MODIFIED, Optional.of(Completeness.COMPLETE));

        assertThat(health()).isEqualTo("0 succeeded");
    }

    @Test
    void aParseErrorCountsAgainstTheSource() {
        attempts.recordVerdict(run, source, AttemptOutcome.PARSE_ERROR, Optional.empty());

        assertThat(health()).isEqualTo("1 never");
    }

    @Test
    void aSkippedAttemptSaysNothingAboutTheSource() {
        attempts.recordVerdict(run, source, AttemptOutcome.SKIPPED, Optional.empty());

        assertThat(health()).isEqualTo("0 never");
    }

    @Test
    void countsTheLatestAttemptsInARowWhoseListingWasCutShort() {
        HarvestRows rows = new HarvestRows(jdbc);
        Optional<Completeness> truncated = Optional.of(Completeness.PARTIAL_TRUNCATED);
        attempts.recordVerdict(run, source, AttemptOutcome.OK_PARTIAL, truncated);
        attempts.recordVerdict(rows.run(), source, AttemptOutcome.OK_FULL, Optional.of(Completeness.COMPLETE));
        attempts.recordVerdict(rows.run(), source, AttemptOutcome.OK_PARTIAL, truncated);
        attempts.recordVerdict(rows.run(), source, AttemptOutcome.OK_PARTIAL, truncated);

        // The complete listing between them ends the row; the truncated one before it is not counted.
        assertThat(attempts.truncatedInARow(source, 30)).isEqualTo(2);
        assertThat(attempts.truncatedInARow(source, 1)).isEqualTo(1);
    }

    @Test
    void anAttemptThatReadNoListingEndsTheRowOfTruncatedOnes() {
        HarvestRows rows = new HarvestRows(jdbc);
        attempts.recordVerdict(run, source, AttemptOutcome.OK_PARTIAL, Optional.of(Completeness.PARTIAL_TRUNCATED));
        attempts.recordVerdict(rows.run(), source, AttemptOutcome.TRANSIENT_ERROR, Optional.empty());

        assertThat(attempts.truncatedInARow(source, 30)).isZero();
    }

    private String column(String name) {
        String sql = "SELECT " + name + " FROM harvest.fetch_attempt WHERE run_id = :run AND source_id = :source";
        return jdbc.sql(sql)
                .param("run", run.value())
                .param("source", source.value())
                .query(String.class)
                .single();
    }

    private String health() {
        String sql = """
                SELECT consecutive_failures || ' '
                       || CASE WHEN last_success_at IS NULL THEN 'never' ELSE 'succeeded' END
                FROM harvest.source WHERE id = :id""";
        return jdbc.sql(sql).param("id", source.value()).query(String.class).single();
    }
}
