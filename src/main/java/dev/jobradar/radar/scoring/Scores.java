package dev.jobradar.radar.scoring;

import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.ContentId;
import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores scores with their terms. A score is keyed by content and by every rule version it was computed under —
 * profile, dictionary and attribute rules — and by nothing else (invariant 6, ADR-0010 addendum), so two intents on
 * one profile share it and a changed weight adds a new score beside the old one.
 */
@Component
public class Scores {

    private final JdbcClient jdbc;
    private final ObjectWriter json;
    private final Clock clock;

    public Scores(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json.writer();
        this.clock = clock;
    }

    /** Stores the score unless one is stored for the same content and versions; it would be the same score. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(ContentId content, Versions versions, Score score) {
        String insert = """
                INSERT INTO radar.score (posting_content_id, profile_version_id, dictionary_version_id,
                                         attributes_version_id, outcome, exclusion_reason, total, computed_at)
                VALUES (:content, :profile, :dictionary, :attributes, :outcome, :reason, :total, :computedAt)
                ON CONFLICT (posting_content_id, profile_version_id, dictionary_version_id, attributes_version_id)
                    DO NOTHING
                RETURNING id""";
        var id = jdbc.sql(insert)
                .param("content", content.value())
                .param("profile", versions.profile().value())
                .param("dictionary", versions.dictionary().value())
                .param("attributes", versions.attributes().value())
                .param("outcome", score.excluded() ? "excluded" : "scored")
                .param("reason", score.exclusion().orElse(null))
                .param("total", score.excluded() ? null : score.total())
                .param("computedAt", OffsetDateTime.now(clock))
                .query(Long.class)
                .optional();
        if (id.isEmpty()) {
            return;
        }
        String term = """
                INSERT INTO radar.score_term (score_id, kind, rule_key, label, points, evidence)
                VALUES (:score, :kind, :rule, :label, :points, CAST(:evidence AS jsonb))""";
        for (Term each : score.terms()) {
            jdbc.sql(term)
                    .param("score", id.get())
                    .param("kind", each.kind().column())
                    .param("rule", each.rule())
                    .param("label", each.label())
                    .param("points", each.points())
                    .param("evidence", json.writeValueAsString(each.evidence()))
                    .update();
        }
    }

    /** The rule versions a score is computed under. */
    public record Versions(RuleSetVersionId profile, RuleSetVersionId dictionary, RuleSetVersionId attributes) {}
}
