package dev.jobradar.harvest.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import dev.jobradar.harvest.source.SourceId;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.HarvestRows;
import java.net.URI;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** A run's status comes from its attempts, never from counters kept on the run (ADR-0006). */
@DatabaseTest
@Transactional
class RunsTest {

    @Autowired
    private Runs runs;

    @Autowired
    private FetchAttempts attempts;

    @Autowired
    private JdbcClient jdbc;

    private HarvestRows rows;
    private SourceId boards;
    private SourceId careers;

    @BeforeEach
    void sources() {
        rows = new HarvestRows(jdbc);
        boards = rows.source(URI.create("https://boards.example.org"));
        careers = rows.source(URI.create("https://careers.example.org"));
    }

    @Test
    void aRunStartsRunning() {
        RunId run = runs.start(RunTrigger.SCHEDULE);

        assertThat(jdbc.sql("SELECT trigger || ' ' || status FROM harvest.run WHERE id = :run")
                        .param("run", run.value())
                        .query(String.class)
                        .single())
                .isEqualTo("schedule running");
    }

    @Test
    void aRunWhoseAttemptsAllSucceededIsCompleted() {
        RunId run = runs.start(RunTrigger.MANUAL);
        attempts.recordVerdict(run, boards, AttemptOutcome.OK_FULL, Optional.of(Completeness.COMPLETE));
        attempts.recordVerdict(run, careers, AttemptOutcome.NOT_MODIFIED, Optional.empty());

        assertThat(runs.finish(run)).isEqualTo(RunStatus.COMPLETED);
    }

    @Test
    void aRunWithSomeFailedAttemptsIsCompletedWithErrors() {
        RunId run = runs.start(RunTrigger.MANUAL);
        attempts.recordVerdict(run, boards, AttemptOutcome.OK_PARTIAL, Optional.of(Completeness.PARTIAL_STRUCTURAL));
        attempts.recordVerdict(run, careers, AttemptOutcome.PARSE_ERROR, Optional.empty());

        assertThat(runs.finish(run)).isEqualTo(RunStatus.COMPLETED_WITH_ERRORS);
    }

    @Test
    void aRunWhoseAttemptsAllFailedHasFailed() {
        RunId run = runs.start(RunTrigger.MANUAL);
        attempts.recordVerdict(run, boards, AttemptOutcome.TRANSIENT_ERROR, Optional.empty());
        attempts.recordVerdict(run, careers, AttemptOutcome.SKIPPED, Optional.empty());

        assertThat(runs.finish(run)).isEqualTo(RunStatus.FAILED);
    }

    @Test
    void anAttemptLeftWithoutAVerdictCountsAsUnsuccessful() {
        RunId run = runs.start(RunTrigger.MANUAL);
        attempts.recordVerdict(run, boards, AttemptOutcome.OK_FULL, Optional.of(Completeness.COMPLETE));
        attempts.open(run, careers, URI.create("https://careers.example.org/jobs"));

        assertThat(runs.finish(run)).isEqualTo(RunStatus.COMPLETED_WITH_ERRORS);
    }

    @Test
    void aRunIsFinishedOnce() {
        RunId run = runs.start(RunTrigger.MANUAL);
        runs.finish(run);

        assertThatIllegalStateException().isThrownBy(() -> runs.finish(run));
    }
}
