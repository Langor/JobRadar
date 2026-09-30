package dev.jobradar.radar.interpretation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jobradar.testing.DatabaseTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DatabaseTest
@Transactional
class RuleSetsTest {

    @Autowired
    private RuleSets ruleSets;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void findsTheVersionItRegisteredBeforeInsteadOfCreatingAnother() {
        RuleSets.Registration first = ruleSets.register(RuleSetKind.MARKET_GATE, Map.of("countries", List.of("RO")));

        RuleSets.Registration again = ruleSets.register(RuleSetKind.MARKET_GATE, Map.of("countries", List.of("RO")));

        assertThat(first.created()).isTrue();
        assertThat(again).isEqualTo(new RuleSets.Registration(first.version(), false));
    }

    @Test
    void registersChangedRulesAsANewVersionAndKeepsTheOld() {
        RuleSetVersionId first = ruleSets.register(RuleSetKind.DICTIONARY, Map.of("skills", List.of("java")))
                .version();

        RuleSetVersionId second = ruleSets.register(RuleSetKind.DICTIONARY, Map.of("skills", List.of("java", "kotlin")))
                .version();

        assertThat(second).isNotEqualTo(first);
        assertThat(contentOf(first)).isEqualTo("{\"skills\": [\"java\"]}");
    }

    @Test
    void keepsTheSameContentOfTwoKindsApart() {
        Map<String, String> rules = Map.of("name", "same");

        RuleSetVersionId gate =
                ruleSets.register(RuleSetKind.MARKET_GATE, rules).version();
        RuleSetVersionId profile =
                ruleSets.register(RuleSetKind.SCORING_PROFILE, rules).version();

        assertThat(gate).isNotEqualTo(profile);
    }

    @Test
    void acceptsEveryKindTheEnumNames() {
        for (RuleSetKind kind : RuleSetKind.values()) {
            assertThat(ruleSets.register(kind, Map.of("kind-test", kind.name())).created())
                    .as(kind.name())
                    .isTrue();
        }
    }

    private String contentOf(RuleSetVersionId version) {
        return jdbc.sql("SELECT content::text FROM radar.rule_set_version WHERE id = :id")
                .param("id", version.value())
                .query(String.class)
                .single();
    }
}
