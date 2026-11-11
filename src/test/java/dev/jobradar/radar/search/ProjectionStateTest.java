package dev.jobradar.radar.search;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.testing.DatabaseTest;
import dev.jobradar.testing.HarvestRows;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class ProjectionStateTest {

    @Autowired
    private ProjectionState state;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void theWatermarkIsTheLatestRunThatClosedAndTheLagIsTheRunsClosedSince() {
        closed("completed");
        RunId latest = closed("completed_with_errors");

        assertThat(state.indexedToTheLatestRun()).contains(latest);
        assertThat(state.runsBehind()).isZero();

        // A run still going is not one the index could have followed; a run that failed read nothing.
        new HarvestRows(jdbc).run();
        closed("failed");
        assertThat(state.runsBehind()).isZero();

        closed("completed");
        RunId newest = closed("completed");
        assertThat(state.runsBehind()).isEqualTo(2);

        assertThat(state.indexedToTheLatestRun()).contains(newest);
        assertThat(state.runsBehind()).isZero();
    }

    private RunId closed(String status) {
        RunId run = new HarvestRows(jdbc).run();
        jdbc.sql("UPDATE harvest.run SET status = :status, finished_at = started_at WHERE id = :id")
                .param("status", status)
                .param("id", run.value())
                .update();
        return run;
    }
}
