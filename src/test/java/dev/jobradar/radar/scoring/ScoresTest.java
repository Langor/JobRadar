package dev.jobradar.radar.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.migration.MarketRows;
import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.testing.DatabaseTest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class ScoresTest {

    @Autowired
    private Scores scores;

    @Autowired
    private RuleSets ruleSets;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void removesTheScoresOfRetiredLayersWithTheirTerms() {
        MarketRows rows = new MarketRows(jdbc);
        long content = rows.market().content();
        RuleSetVersionId oldest = profile("city", 1);
        RuleSetVersionId before = profile("city", 2);
        RuleSetVersionId inForce = profile("city", 3);
        RuleSetVersionId other = profile("remote", 1);
        RuleSetVersionId attributes = new RuleSetVersionId(rows.ruleSet("attribute_precedence"));
        RuleSetVersionId retiredAttributes = new RuleSetVersionId(rows.ruleSet("attribute_precedence"));
        RuleSetVersionId dictionary = new RuleSetVersionId(rows.ruleSet("dictionary"));
        long current = score(content, inForce, dictionary, attributes);
        long ofTheVersionBefore = score(content, before, dictionary, attributes);
        long ofAnotherProfile = score(content, other, dictionary, attributes);
        long ofAnOlderProfile = score(content, oldest, dictionary, attributes);
        long underRetiredAttributes = score(content, inForce, dictionary, retiredAttributes);
        term(ofAnOlderProfile);
        term(current);

        int removed = scores.pruneRetired(List.of(inForce, other), List.of(attributes), List.of(dictionary));

        assertThat(removed).isEqualTo(2);
        assertThat(jdbc.sql("SELECT id FROM radar.score WHERE posting_content_id = :content ORDER BY id")
                        .param("content", content)
                        .query(Long.class)
                        .list())
                .containsExactly(current, ofTheVersionBefore, ofAnotherProfile)
                .doesNotContain(ofAnOlderProfile, underRetiredAttributes);
        assertThat(jdbc.sql("SELECT score_id FROM radar.score_term WHERE score_id IN (:kept, :retired)")
                        .param("kept", current)
                        .param("retired", ofAnOlderProfile)
                        .query(Long.class)
                        .list())
                .as("a retired score's terms go with it")
                .containsExactly(current);
    }

    /** A version of the profile of this name; the points only make its content, and so its version, another one. */
    private RuleSetVersionId profile(String name, int points) {
        return ruleSets.register(RuleSetKind.SCORING_PROFILE, Map.of("name", name, "points", points))
                .version();
    }

    private long score(long content, RuleSetVersionId profile, RuleSetVersionId dictionary, RuleSetVersionId rules) {
        String sql = """
                INSERT INTO radar.score (posting_content_id, profile_version_id, dictionary_version_id,
                                         attributes_version_id, outcome, total, computed_at)
                VALUES (:content, :profile, :dictionary, :attributes, 'scored', 36, :computedAt)
                RETURNING id""";
        return jdbc.sql(sql)
                .param("content", content)
                .param("profile", profile.value())
                .param("dictionary", dictionary.value())
                .param("attributes", rules.value())
                .param("computedAt", OffsetDateTime.parse("2026-11-11T12:00:00Z"))
                .query(Long.class)
                .single();
    }

    private void term(long score) {
        String sql = """
                INSERT INTO radar.score_term (score_id, kind, rule_key, label, points, evidence)
                VALUES (:score, 'core', 'java', 'Java', 2, '{}')""";
        jdbc.sql(sql).param("score", score).update();
    }
}
