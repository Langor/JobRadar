package dev.jobradar.radar.scoring;

import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.ContentId;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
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

    /**
     * Removes the scores computed under a retired layer: one whose attribute rules or dictionary are not among those
     * kept, or whose profile is neither in force nor the version of the same profile before it. A score is a function
     * of its content and versions (invariant 6), so nothing is lost that the kept rules cannot compute again.
     *
     * @param profilesInForce the profile versions the intents name
     * @param attributes the attribute rule versions whose layers were kept
     * @param dictionaries the dictionary versions whose layers were kept
     * @return how many scores went, their terms with them
     */
    @Transactional
    public int pruneRetired(
            Collection<RuleSetVersionId> profilesInForce,
            Collection<RuleSetVersionId> attributes,
            Collection<RuleSetVersionId> dictionaries) {
        Long[] inForce = numbers(profilesInForce);
        // A profile is one file entry registered again at each edit, so its versions share the name they carry.
        String kept = """
                SELECT now.id FROM radar.rule_set_version now WHERE now.id = ANY (:inForce)
                UNION
                SELECT max(before.id)
                FROM radar.rule_set_version now
                JOIN radar.rule_set_version before
                  ON before.kind = now.kind AND before.id <> now.id
                 AND before.content ->> 'name' = now.content ->> 'name'
                WHERE now.id = ANY (:inForce) AND before.id <> ALL (:inForce)
                GROUP BY now.id""";
        Long[] profiles = jdbc.sql(kept)
                .param("inForce", inForce)
                .query(Long.class)
                .list()
                .toArray(Long[]::new);
        String retired = """
                NOT (profile_version_id = ANY (:profiles)
                     AND attributes_version_id = ANY (:attributes)
                     AND dictionary_version_id = ANY (:dictionaries))""";
        jdbc.sql("DELETE FROM radar.score_term WHERE score_id IN (SELECT id FROM radar.score WHERE " + retired + ")")
                .param("profiles", profiles)
                .param("attributes", numbers(attributes))
                .param("dictionaries", numbers(dictionaries))
                .update();
        return jdbc.sql("DELETE FROM radar.score WHERE " + retired)
                .param("profiles", profiles)
                .param("attributes", numbers(attributes))
                .param("dictionaries", numbers(dictionaries))
                .update();
    }

    private static Long[] numbers(Collection<RuleSetVersionId> versions) {
        return versions.stream().map(RuleSetVersionId::value).toArray(Long[]::new);
    }

    /** The rule versions a score is computed under. */
    public record Versions(RuleSetVersionId profile, RuleSetVersionId dictionary, RuleSetVersionId attributes) {}
}
