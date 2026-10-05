package dev.jobradar.radar.scan;

import dev.jobradar.radar.interpretation.AttributeRules;
import dev.jobradar.radar.interpretation.CanonicalContent;
import dev.jobradar.radar.interpretation.Interpreter;
import dev.jobradar.radar.interpretation.NormalisationRules;
import dev.jobradar.radar.interpretation.Normaliser;
import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.radar.interpretation.SkillDictionary;
import dev.jobradar.radar.person.Intents;
import dev.jobradar.radar.scoring.Scorer;
import dev.jobradar.radar.scoring.ScoringProfile;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * The rule versions a run interprets and scores under: the committed dictionary and attribute rules, registered by
 * their content so an unchanged file keeps its version (ADR-0008), and the profile version each intent names. Read
 * once per process; the application runs once and exits, and a changed file means a restart anyway (ADR-0009).
 */
@Component
public class RulesInForce {

    static final String ATTRIBUTES = "rules/attributes.yml";
    static final String NORMALISATION = "rules/normalisation.yml";

    private final RuleSets ruleSets;
    private final Intents intents;
    private Rules rules;

    public RulesInForce(RuleSets ruleSets, Intents intents) {
        this.ruleSets = ruleSets;
        this.intents = intents;
    }

    public synchronized Rules current() {
        if (rules == null) {
            SkillDictionary dictionary =
                    ConfigurationFiles.readResource(ConfigurationImport.DICTIONARY, SkillDictionary.class);
            AttributeRules attributes = ConfigurationFiles.readResource(ATTRIBUTES, AttributeRules.class);
            RuleSetVersionId dictionaryVersion =
                    ruleSets.register(RuleSetKind.DICTIONARY, dictionary).version();
            // The attribute rules read a stack from the dictionary's skills, so the dictionary they read is part of
            // their version: a new dictionary derives the attributes again (ADR-0008 addendum of 2026-10-02).
            RuleSetVersionId attributesVersion = ruleSets.register(
                            RuleSetKind.ATTRIBUTE_PRECEDENCE,
                            new AttributesReading(
                                    attributes, CanonicalContent.of(dictionary).sha256()))
                    .version();
            NormalisationRules normalisation = ConfigurationFiles.readResource(NORMALISATION, NormalisationRules.class);
            RuleSetVersionId normalisationVersion =
                    ruleSets.register(RuleSetKind.NORMALISATION, normalisation).version();
            Map<RuleSetVersionId, ScoringProfile> profiles = new LinkedHashMap<>();
            for (Intents.Intent intent : intents.all()) {
                profiles.computeIfAbsent(intent.profile(), version -> ruleSets.read(version, ScoringProfile.class));
            }
            rules = new Rules(
                    new Interpreter(attributes, dictionary),
                    new Scorer(dictionary),
                    dictionaryVersion,
                    attributesVersion,
                    profiles,
                    new Normaliser(normalisation),
                    normalisationVersion);
        }
        return rules;
    }

    /** The attribute rules as registered: the file, and the hash of the dictionary whose skills they read. */
    record AttributesReading(AttributeRules rules, String dictionary) {}

    /**
     * Everything interpretation, scoring and linking need, with the versions results are stored under.
     *
     * @param normaliser the forms of names and titles one position is recognised by across sources
     */
    public record Rules(
            Interpreter interpreter,
            Scorer scorer,
            RuleSetVersionId dictionary,
            RuleSetVersionId attributes,
            Map<RuleSetVersionId, ScoringProfile> profiles,
            Normaliser normaliser,
            RuleSetVersionId normalisation) {

        public Rules {
            Objects.requireNonNull(interpreter, "interpreter");
            Objects.requireNonNull(scorer, "scorer");
            profiles = Map.copyOf(profiles);
            Objects.requireNonNull(normaliser, "normaliser");
            Objects.requireNonNull(normalisation, "normalisation");
        }

        public List<RuleSetVersionId> profileVersions() {
            return List.copyOf(profiles.keySet());
        }
    }
}
