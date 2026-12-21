package dev.jobradar.radar.scan;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.AttemptOutcome;
import dev.jobradar.radar.adapter.Archived;
import dev.jobradar.radar.company.ExtractionKind;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RunReportTest {

    @Test
    void namesTheBoardsWhoseListingWasCutShortRunAfterRun() {
        List<String> notes = RunReport.notes(
                List.of(truncated("example:zeta", 30), truncated("example:alpha", 5), truncated("example:once", 1)),
                List.of());

        assertThat(notes)
                .containsExactly("2 board(s) had their listing cut short in each of their last 5 runs or more, so no"
                        + " posting of theirs can be found gone and closed ones stay as open: example:alpha,"
                        + " example:zeta. See Coverage.");
    }

    @Test
    void aListingCutShortForLessThanAWeekOfRunsIsNoNote() {
        // A host that refuses for a few days recovers by itself; the note is for a listing that never ends.
        assertThat(RunReport.notes(List.of(truncated("example:refused", 4), truncated("example:whole", 0)), List.of()))
                .isEmpty();
    }

    @Test
    void namesTheHostsOfCopiesThatCouldNotBeProcessed() {
        List<String> notes = RunReport.notes(
                List.of(),
                List.of(
                        new FollowedHost.Failure("zeta.example.org", "IllegalStateException: broken"),
                        new FollowedHost.Failure("alpha.example.org", "PrunedSnapshot: gone")));

        assertThat(notes)
                .containsExactly("2 host(s) the copies link to could not be processed in this run; their copies are as"
                        + " before and are read again in the next one: alpha.example.org, zeta.example.org. See Pages"
                        + " the copies link to.");
    }

    private static SourceOutcome truncated(String key, int runsInARow) {
        return new SourceOutcome(
                Archived.board(key, "https://jobs.example.org/listing", ExtractionKind.EMBEDDED_JSON, "example", null),
                Optional.of(runsInARow == 0 ? AttemptOutcome.OK_FULL : AttemptOutcome.OK_PARTIAL),
                3,
                runsInARow == 0 ? "complete" : "partial_truncated",
                0,
                List.of(),
                runsInARow);
    }
}
