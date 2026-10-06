package dev.jobradar.radar.notify;

import dev.jobradar.harvest.run.RunId;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.report.Findings;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Queues, after a run, what each active subscription delivers (ADR-0016): one notification per vacancy, keyed by the
 * posting it is shown through and never repeated for another posting of the same vacancy, so a vacancy reaches a
 * subscription once however often it qualifies, however often a run is repeated; and one per run, the line a digest
 * opens with. Delivery is a separate step, so a queue filled while the channel is down
 * is sent when it is back.
 */
@Component
public class Digests {

    private final JdbcClient jdbc;
    private final Findings findings;
    private final Clock clock;
    private final ObjectWriter json;

    public Digests(JdbcClient jdbc, Findings findings, Clock clock, JsonMapper json) {
        this.jdbc = jdbc;
        this.findings = findings;
        this.clock = clock;
        this.json = json.writer();
    }

    /** Queues the run's digest for every active subscription and returns how many vacancies were queued. */
    @Transactional
    public int prepare(RunSummary run, RuleSetVersionId dictionary, RuleSetVersionId attributes) {
        List<Subscription> subscriptions = subscriptions();
        if (subscriptions.isEmpty()) {
            return 0;
        }
        // Returns to the market are read from the earliest delivery any subscription counts from.
        Optional<RunId> earliest = subscriptions.stream()
                .map(Subscription::lastDelivered)
                .flatMap(Optional::stream)
                .min((a, b) -> Long.compare(a.value(), b.value()));
        Map<Long, List<Findings.Finding>> shown = findings.shown(dictionary, attributes, earliest);
        OffsetDateTime now = OffsetDateTime.now(clock);
        int queued = 0;
        for (Subscription subscription : subscriptions) {
            List<Findings.Finding> found = shown.getOrDefault(subscription.intent(), List.of());
            for (DigestSelection.Selected selected : DigestSelection.select(
                    found,
                    subscription.minScore(),
                    subscription.maxAgeDays(),
                    subscription.lastDelivered(),
                    now.toInstant())) {
                Findings.Finding finding = selected.finding();
                Notes.VacancyNote note = new Notes.VacancyNote(
                        Notes.VACANCY,
                        subscription.intentName(),
                        run.run().value(),
                        finding.section().name().toLowerCase(Locale.ROOT),
                        finding.posting(),
                        finding.title(),
                        finding.url().orElse(null),
                        finding.employer().orElse(null),
                        finding.where(),
                        finding.score(),
                        finding.published()
                                .map(date -> LocalDate.ofInstant(date, ZoneOffset.UTC)
                                        .toString())
                                .orElse(null),
                        finding.unknown(),
                        selected.event().name().toLowerCase(Locale.ROOT),
                        finding.alsoOn());
                queued += enqueueVacancy(subscription.id(), finding, json.writeValueAsString(note), now);
            }
            Notes.RunNote line = new Notes.RunNote(
                    Notes.RUN,
                    subscription.intentName(),
                    run.run().value(),
                    run.finishedAt().toString(),
                    run.boards(),
                    run.failed(),
                    DigestSelection.undated(found, subscription.minScore(), subscription.lastDelivered()),
                    run.report().stream()
                            .map(file -> file.toAbsolutePath().toString())
                            .toList());
            enqueue(subscription.id(), "run:" + run.run().value(), json.writeValueAsString(line), now);
        }
        return queued;
    }

    // A vacancy reaches a subscription once, through whichever of its postings: one delivered before it was linked to
    // the others, or before the others were seen, is the vacancy delivered (ADR-0016 addendum of 2026-10-05).
    private int enqueueVacancy(long subscription, Findings.Finding finding, String payload, OffsetDateTime now) {
        String sql = """
                INSERT INTO person.notification (subscription_id, dedup_key, payload, created_at, not_before)
                SELECT :subscription, :key, CAST(:payload AS jsonb), :now, :now
                WHERE NOT EXISTS (SELECT 1 FROM person.notification
                                  WHERE subscription_id = :subscription AND dedup_key = ANY(:keys))
                ON CONFLICT (subscription_id, dedup_key) DO NOTHING""";
        return jdbc.sql(sql)
                .param("subscription", subscription)
                .param("key", "posting:" + finding.posting())
                .param("payload", payload)
                .param("now", now)
                .param(
                        "keys",
                        finding.postings().stream()
                                .map(posting -> "posting:" + posting)
                                .toArray(String[]::new))
                .update();
    }

    private int enqueue(long subscription, String key, String payload, OffsetDateTime now) {
        String sql = """
                INSERT INTO person.notification (subscription_id, dedup_key, payload, created_at, not_before)
                VALUES (:subscription, :key, CAST(:payload AS jsonb), :now, :now)
                ON CONFLICT (subscription_id, dedup_key) DO NOTHING""";
        return jdbc.sql(sql)
                .param("subscription", subscription)
                .param("key", key)
                .param("payload", payload)
                .param("now", now)
                .update();
    }

    private List<Subscription> subscriptions() {
        String sql = """
                SELECT s.id, s.intent_id, i.name, s.min_score, s.max_age_days, s.last_delivered_run_id
                FROM person.subscription s JOIN person.intent i ON i.id = s.intent_id
                WHERE s.active AND s.mode = 'digest'
                ORDER BY i.name, s.id""";
        return jdbc.sql(sql)
                .query((row, n) -> {
                    // wasNull speaks of the column read last, so the watermark is read on its own.
                    long delivered = row.getLong("last_delivered_run_id");
                    Optional<RunId> lastDelivered =
                            row.wasNull() ? Optional.empty() : Optional.of(new RunId(delivered));
                    return new Subscription(
                            row.getLong("id"),
                            row.getLong("intent_id"),
                            row.getString("name"),
                            row.getInt("min_score"),
                            row.getInt("max_age_days"),
                            lastDelivered);
                })
                .list();
    }

    private record Subscription(
            long id, long intent, String intentName, int minScore, int maxAgeDays, Optional<RunId> lastDelivered) {}
}
