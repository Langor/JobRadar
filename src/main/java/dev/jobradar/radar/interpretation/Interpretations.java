package dev.jobradar.radar.interpretation;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores what interpretation derived: attributes and skill mentions keyed by the rule versions that produced them,
 * so results of earlier versions stay and stay comparable (ADR-0008), and the posting's current flags.
 *
 * <p>Content versions and postings are given by their numbers, not by radar.posting's typed ids: postings belong to
 * boards, boards speak this package's vocabulary, and a typed id here would close that circle (ADR-0011 rule 5).
 */
@Component
public class Interpretations {

    private final JdbcClient jdbc;
    private final ObjectWriter json;
    private final Clock clock;

    public Interpretations(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json.writer();
        this.clock = clock;
    }

    /**
     * Stores an interpretation under its rule versions, unless one is stored already: an interpretation is a
     * function of the content and the versions, so a second one would be the same.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(
            long content, Interpretation interpretation, RuleSetVersionId attributes, RuleSetVersionId dictionary) {
        String stored = """
                SELECT EXISTS (SELECT 1 FROM radar.attribute
                               WHERE posting_content_id = :content AND rules_version_id = :rules)""";
        boolean derived = jdbc.sql(stored)
                .param("content", content)
                .param("rules", attributes.value())
                .query(Boolean.class)
                .single();
        if (!derived) {
            String insert = """
                    INSERT INTO radar.attribute (posting_content_id, attribute, value, provenance, confidence, evidence,
                                                 rules_version_id, is_effective)
                    VALUES (:content, :attribute, :value, :provenance, :confidence, CAST(:evidence AS jsonb), :rules,
                            :effective)""";
            for (Interpretation.Derived attribute : interpretation.attributes()) {
                jdbc.sql(insert)
                        .param("content", content)
                        .param("attribute", attribute.attribute().column())
                        .param("value", attribute.value())
                        .param("provenance", attribute.provenance().name().toLowerCase(Locale.ROOT))
                        .param("confidence", attribute.high() ? "high" : "low")
                        .param("evidence", json.writeValueAsString(attribute.evidence()))
                        .param("rules", attributes.value())
                        .param("effective", attribute.effective())
                        .update();
            }
        }
        String mention = """
                INSERT INTO radar.skill_mention (posting_content_id, dictionary_version_id, skill_key, matched_alias,
                                                 in_title)
                VALUES (:content, :dictionary, :skill, :alias, :inTitle)
                ON CONFLICT (posting_content_id, dictionary_version_id, skill_key) DO NOTHING""";
        for (SkillMatcher.Mention skill : interpretation.skills()) {
            jdbc.sql(mention)
                    .param("content", content)
                    .param("dictionary", dictionary.value())
                    .param("skill", skill.skill())
                    .param("alias", skill.alias())
                    .param("inTitle", skill.inTitle())
                    .update();
        }
    }

    /**
     * Replaces a posting's flags with the ones it has now: a projection like presence, recomputed whole, with no
     * rule version of its own.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void flag(long posting, Map<Flag, Map<String, String>> flags) {
        jdbc.sql("DELETE FROM radar.posting_flag WHERE posting_id = :posting")
                .param("posting", posting)
                .update();
        String insert = """
                INSERT INTO radar.posting_flag (posting_id, flag, reasons, computed_at)
                VALUES (:posting, :flag, CAST(:reasons AS jsonb), :computedAt)""";
        flags.forEach((flag, reasons) -> jdbc.sql(insert)
                .param("posting", posting)
                .param("flag", flag.name().toLowerCase(Locale.ROOT))
                .param("reasons", json.writeValueAsString(reasons))
                .param("computedAt", OffsetDateTime.now(clock))
                .update());
    }

    /**
     * Removes the attribute and skill layers that are neither the ones in force nor the latest before them. A layer
     * is kept per rule version so two versions can be compared (ADR-0008); every edit of the rules adds one, and
     * twelve retired layers were 85% of the largest table. The previous one stays for that comparison, and the one
     * in force is kept by name: a rule file put back as it was is found again under its old, lower number.
     *
     * @return the versions whose layers stay, for the scores computed under them, and how many rows went
     */
    @Transactional
    public Kept pruneRetired(RuleSetVersionId attributes, RuleSetVersionId dictionary) {
        String previousAttributes = """
                SELECT COALESCE(max(rules_version_id), :current) FROM radar.attribute
                WHERE rules_version_id <> :current""";
        long attributesBefore = jdbc.sql(previousAttributes)
                .param("current", attributes.value())
                .query(Long.class)
                .single();
        String retiredAttributes = """
                DELETE FROM radar.attribute
                WHERE rules_version_id <> :current AND rules_version_id <> :before""";
        int attributeRows = jdbc.sql(retiredAttributes)
                .param("current", attributes.value())
                .param("before", attributesBefore)
                .update();
        String previousDictionary = """
                SELECT COALESCE(max(dictionary_version_id), :current) FROM radar.skill_mention
                WHERE dictionary_version_id <> :current""";
        long dictionaryBefore = jdbc.sql(previousDictionary)
                .param("current", dictionary.value())
                .query(Long.class)
                .single();
        String retiredMentions = """
                DELETE FROM radar.skill_mention
                WHERE dictionary_version_id <> :current AND dictionary_version_id <> :before""";
        int mentionRows = jdbc.sql(retiredMentions)
                .param("current", dictionary.value())
                .param("before", dictionaryBefore)
                .update();
        return new Kept(
                List.copyOf(new LinkedHashSet<>(List.of(attributes, new RuleSetVersionId(attributesBefore)))),
                List.copyOf(new LinkedHashSet<>(List.of(dictionary, new RuleSetVersionId(dictionaryBefore)))),
                attributeRows,
                mentionRows);
    }

    /**
     * The layers pruning left, and what it removed.
     *
     * @param attributes the attribute rule versions whose layers stay: the one in force, then the one before it
     * @param dictionaries the dictionary versions whose skill mentions stay, in the same order
     */
    public record Kept(
            List<RuleSetVersionId> attributes,
            List<RuleSetVersionId> dictionaries,
            int attributeRows,
            int mentionRows) {

        public Kept {
            attributes = List.copyOf(attributes);
            dictionaries = List.copyOf(dictionaries);
        }
    }

    /** Mirrors radar.posting_flag.flag. */
    public enum Flag {
        EVERGREEN,
        INCOMPLETE_SOURCE,
        DATE_UNKNOWN,
        NEEDS_REVIEW
    }
}
