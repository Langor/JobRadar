package dev.jobradar.radar.scoring;

import dev.jobradar.radar.interpretation.RuleSetKind;
import dev.jobradar.radar.interpretation.RuleSets;
import dev.jobradar.radar.interpretation.SkillDictionary;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Registers each scoring profile as a rule set version of its own (ADR-0008). A profile whose content has not
 * changed finds its existing version, so two identical profiles share one version and one set of scores.
 */
@Component
public final class ScoringProfiles {

    private final RuleSets ruleSets;

    public ScoringProfiles(RuleSets ruleSets) {
        this.ruleSets = ruleSets;
    }

    /** What the profiles name that the dictionary does not define. Empty when they can be registered. */
    public static List<String> problems(ScoringProfileFile file, SkillDictionary dictionary) {
        return file.profiles().stream()
                .flatMap(profile -> profile.problemsWith(dictionary).stream())
                .toList();
    }

    /** The version of each profile, by profile name. */
    public Map<String, RuleSets.Registration> register(ScoringProfileFile file, SkillDictionary dictionary) {
        List<String> problems = problems(file, dictionary);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("Scoring profiles do not fit the dictionary: " + problems);
        }
        Map<String, RuleSets.Registration> versions = new LinkedHashMap<>();
        for (ScoringProfile profile : file.profiles()) {
            versions.put(profile.name(), ruleSets.register(RuleSetKind.SCORING_PROFILE, profile));
        }
        return versions;
    }
}
