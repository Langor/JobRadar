package dev.jobradar.radar.notify;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.report.Findings;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Which of an intent's vacancies a subscription delivers (ADR-0016 points 2 to 5): a match — the ones that need a look
 * stay in the report (ADR-0016 addendum of 2026-10-05) — scoring at least the subscription's minimum, published —
 * really published, never estimated, or first listed on a board that states no dates and is read whole (ADR-0016
 * addendum of 2026-11-25) — within its maximum age. A vacancy that only came back after being gone is not a find.
 * Whether it was delivered before is the queue's to know, by its key; this says only what qualifies now and why.
 */
final class DigestSelection {

    private DigestSelection() {}

    /** A vacancy to deliver, and the event that made it one. */
    record Selected(Findings.Finding finding, Event event) {}

    /**
     * What a vacancy is delivered as: new to the system since the last delivery, or one seen before that only now
     * crosses the thresholds — after its content changed, or the rules did.
     */
    enum Event {
        APPEARED,
        CROSSED
    }

    static List<Selected> select(
            List<Findings.Finding> findings, int minScore, int maxAgeDays, Optional<RunId> lastDelivered, Instant now) {
        Instant oldest = now.minus(Duration.ofDays(maxAgeDays));
        List<Selected> selected = new ArrayList<>();
        for (Findings.Finding finding : findings) {
            if (finding.section() != Findings.Section.MATCH || finding.score() < minScore) {
                continue;
            }
            if (finding.published().filter(date -> !date.isBefore(oldest)).isEmpty()) {
                continue;
            }
            boolean seenBefore = lastDelivered
                    .filter(run -> finding.firstSeenRun().value() <= run.value())
                    .isPresent();
            boolean cameBack = finding.reappeared()
                    .filter(run -> lastDelivered.isEmpty()
                            || run.value() > lastDelivered.get().value())
                    .isPresent();
            if (seenBefore && cameBack) {
                continue;
            }
            selected.add(new Selected(finding, seenBefore ? Event.CROSSED : Event.APPEARED));
        }
        return selected;
    }

    /** How many of the vacancies without a date are new since the last delivery and score enough: said, not sent. */
    static int undated(List<Findings.Finding> findings, int minScore, Optional<RunId> lastDelivered) {
        return (int) findings.stream()
                .filter(finding -> finding.section() == Findings.Section.UNDATED && finding.score() >= minScore)
                .filter(finding -> lastDelivered
                        .map(run -> finding.firstSeenRun().value() > run.value())
                        .orElse(true))
                .count();
    }
}
