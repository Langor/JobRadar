package dev.jobradar.radar.interpretation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.migration.MarketRows;
import dev.jobradar.testing.DatabaseTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class InterpretationsTest {

    @Autowired
    private Interpretations interpretations;

    @Autowired
    private JdbcClient jdbc;

    private MarketRows rows;
    private long content;

    @BeforeEach
    void content() {
        rows = new MarketRows(jdbc);
        content = rows.market().content();
    }

    @Test
    void keepsTheLayersInForceAndTheOnesBeforeThemAndRemovesTheOlder() {
        long oldest = layer();
        long before = layer();
        long inForce = layer();
        long oldDictionary = mentions();
        long dictionaryBefore = mentions();
        long dictionary = mentions();

        Interpretations.Kept kept =
                interpretations.pruneRetired(new RuleSetVersionId(inForce), new RuleSetVersionId(dictionary));

        assertThat(kept.attributes()).containsExactly(new RuleSetVersionId(inForce), new RuleSetVersionId(before));
        assertThat(kept.dictionaries())
                .containsExactly(new RuleSetVersionId(dictionary), new RuleSetVersionId(dictionaryBefore));
        assertThat(kept.attributeRows()).isEqualTo(1);
        assertThat(kept.mentionRows()).isEqualTo(1);
        assertThat(layers()).containsExactly(before, inForce).doesNotContain(oldest);
        assertThat(dictionaries()).containsExactly(dictionaryBefore, dictionary).doesNotContain(oldDictionary);
    }

    @Test
    void keepsTheLayerInForceWhenItsRulesWerePutBackUnderAnOlderNumber() {
        long putBack = layer();
        long between = layer();
        long replaced = layer();

        Interpretations.Kept kept =
                interpretations.pruneRetired(new RuleSetVersionId(putBack), new RuleSetVersionId(mentions()));

        // The rules in force are the oldest by number; the layer before them is the one they replaced.
        assertThat(kept.attributes()).containsExactly(new RuleSetVersionId(putBack), new RuleSetVersionId(replaced));
        assertThat(layers()).containsExactly(putBack, replaced).doesNotContain(between);
    }

    @Test
    void removesNothingWhereOnlyTheLayerInForceExists() {
        long inForce = layer();
        long dictionary = mentions();

        Interpretations.Kept kept =
                interpretations.pruneRetired(new RuleSetVersionId(inForce), new RuleSetVersionId(dictionary));

        assertThat(kept.attributes()).containsExactly(new RuleSetVersionId(inForce));
        assertThat(kept.attributeRows() + kept.mentionRows()).isZero();
        assertThat(layers()).containsExactly(inForce);
    }

    /** An attribute of the content under a new version of the attribute rules. */
    private long layer() {
        long version = rows.ruleSet("attribute_precedence");
        String sql = """
                INSERT INTO radar.attribute (posting_content_id, attribute, value, provenance, confidence, evidence,
                                             rules_version_id, is_effective)
                VALUES (:content, 'role_family', 'backend', 'text_inference', 'low', '{}', :version, true)""";
        jdbc.sql(sql).param("content", content).param("version", version).update();
        return version;
    }

    /** A skill of the content under a new version of the dictionary. */
    private long mentions() {
        long version = rows.ruleSet("dictionary");
        String sql = """
                INSERT INTO radar.skill_mention (posting_content_id, dictionary_version_id, skill_key, matched_alias,
                                                 in_title)
                VALUES (:content, :version, 'java', 'Java', true)""";
        jdbc.sql(sql).param("content", content).param("version", version).update();
        return version;
    }

    private List<Long> layers() {
        String sql = "SELECT rules_version_id FROM radar.attribute WHERE posting_content_id = :content ORDER BY 1";
        return jdbc.sql(sql).param("content", content).query(Long.class).list();
    }

    private List<Long> dictionaries() {
        String sql = """
                SELECT dictionary_version_id FROM radar.skill_mention WHERE posting_content_id = :content
                ORDER BY 1""";
        return jdbc.sql(sql).param("content", content).query(Long.class).list();
    }
}
