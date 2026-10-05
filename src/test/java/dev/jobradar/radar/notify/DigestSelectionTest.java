package dev.jobradar.radar.notify;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.report.Findings;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DigestSelectionTest {

    private static final Instant NOW = Instant.parse("2026-10-02T09:00:00Z");
    private static final Optional<RunId> DELIVERED_AT_RUN_10 = Optional.of(new RunId(10));

    @Test
    void deliversWhatCrossesBothThresholds() {
        Findings.Finding fresh = finding(1, Findings.Section.MATCH, 25, days(2), 11, Optional.empty());
        Findings.Finding weak = finding(2, Findings.Section.MATCH, 12, days(2), 11, Optional.empty());
        Findings.Finding old = finding(3, Findings.Section.MATCH, 40, days(20), 11, Optional.empty());
        Findings.Finding undated = finding(4, Findings.Section.UNDATED, 40, Optional.empty(), 11, Optional.empty());

        List<DigestSelection.Selected> selected =
                DigestSelection.select(List.of(fresh, weak, old, undated), 20, 7, DELIVERED_AT_RUN_10, NOW);

        // ADR-0016 point 5: score alone is not enough, and a date is only ever the real one (point 4).
        assertThat(selected).extracting(chosen -> chosen.finding().posting()).containsExactly(1L);
        assertThat(selected.getFirst().event()).isEqualTo(DigestSelection.Event.APPEARED);
        assertThat(DigestSelection.undated(List.of(fresh, undated), 20, DELIVERED_AT_RUN_10))
                .isEqualTo(1);
    }

    @Test
    void deliversAMaybeLikeAMatch() {
        Findings.Finding maybe = finding(5, Findings.Section.LOOK, 30, days(1), 11, Optional.empty());

        assertThat(DigestSelection.select(List.of(maybe), 20, 7, DELIVERED_AT_RUN_10, NOW))
                .singleElement()
                .satisfies(chosen -> assertThat(chosen.finding().section()).isEqualTo(Findings.Section.LOOK));
    }

    @Test
    void neitherDeliversAReturnNorTakesItForNewButTellsACrossingFromAFind() {
        Findings.Finding back = finding(6, Findings.Section.MATCH, 30, days(3), 4, Optional.of(new RunId(11)));
        Findings.Finding crossed = finding(7, Findings.Section.MATCH, 30, days(3), 4, Optional.empty());

        List<DigestSelection.Selected> selected =
                DigestSelection.select(List.of(back, crossed), 20, 7, DELIVERED_AT_RUN_10, NOW);

        // ADR-0016 point 3: reappeared is not new; point 5: first crossing the threshold is an event of its own.
        assertThat(selected).singleElement().satisfies(chosen -> {
            assertThat(chosen.finding().posting()).isEqualTo(7L);
            assertThat(chosen.event()).isEqualTo(DigestSelection.Event.CROSSED);
        });
    }

    @Test
    void takesEverythingFreshAsNewBeforeTheFirstDelivery() {
        Findings.Finding seen = finding(8, Findings.Section.MATCH, 30, days(3), 4, Optional.of(new RunId(3)));

        assertThat(DigestSelection.select(List.of(seen), 20, 7, Optional.empty(), NOW))
                .singleElement()
                .satisfies(chosen -> assertThat(chosen.event()).isEqualTo(DigestSelection.Event.APPEARED));
    }

    private static Optional<Instant> days(int ago) {
        return Optional.of(NOW.minus(Duration.ofDays(ago)));
    }

    private static Findings.Finding finding(
            long posting,
            Findings.Section section,
            int score,
            Optional<Instant> published,
            long firstSeenRun,
            Optional<RunId> reappeared) {
        return new Findings.Finding(
                posting,
                section,
                "Senior Java Developer",
                Optional.of("https://boards.example.org/" + posting),
                Optional.of("Example"),
                "Bucharest, hybrid",
                score,
                published,
                new RunId(firstSeenRun),
                section == Findings.Section.LOOK ? List.of("level unknown (nothing in the posting says)") : List.of(),
                reappeared,
                List.of(posting),
                List.of());
    }
}
