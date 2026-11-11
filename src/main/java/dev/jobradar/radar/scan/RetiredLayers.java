package dev.jobradar.radar.scan;

import dev.jobradar.radar.interpretation.Interpretations;
import dev.jobradar.radar.scoring.Scores;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Bounds what the versioned results cost on disk: once a run or a rebuild has interpreted under the rules in force,
 * the layers of attributes, skill mentions and scores older than the one before them are removed (ADR-0008 addendum
 * of 2026-11-11). Everything read by a report, the index or a digest is read under the versions in force; the layer
 * before them stays so a change of rules can still be compared with what it replaced.
 */
@Component
public class RetiredLayers {

    private static final Logger LOG = LoggerFactory.getLogger(RetiredLayers.class);

    private final Interpretations interpretations;
    private final Scores scores;
    private final RulesInForce rules;

    public RetiredLayers(Interpretations interpretations, Scores scores, RulesInForce rules) {
        this.interpretations = interpretations;
        this.scores = scores;
        this.rules = rules;
    }

    /**
     * Two commits, the attributes and mentions first. A score whose attribute layer is gone for a moment is read by
     * nothing, since every read names the versions in force.
     */
    public void prune() {
        RulesInForce.Rules inForce = rules.current();
        Interpretations.Kept kept = interpretations.pruneRetired(inForce.attributes(), inForce.dictionary());
        int retiredScores = scores.pruneRetired(inForce.profileVersions(), kept.attributes(), kept.dictionaries());
        if (kept.attributeRows() + kept.mentionRows() + retiredScores > 0) {
            LOG.info(
                    "Removed retired layers: {} attribute row(s), {} skill mention(s), {} score(s); kept attribute"
                            + " rules {} and dictionaries {}",
                    kept.attributeRows(),
                    kept.mentionRows(),
                    retiredScores,
                    kept.attributes().stream().map(version -> version.value()).toList(),
                    kept.dictionaries().stream().map(version -> version.value()).toList());
        }
    }
}
