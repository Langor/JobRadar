package dev.jobradar.radar.interpretation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Finds the dictionary's skills in a posting, on word boundaries (invariant 12). A skill is mentioned once per
 * content version however often it occurs, with the alias that found it and whether the title names it; a parent is
 * mentioned whenever its child is, so OpenShift also yields Kubernetes (ADR-0013, ADR-0017).
 */
public class SkillMatcher {

    private final Map<String, SkillDictionary.Skill> byKey = new LinkedHashMap<>();
    private final Map<String, Pattern> folded = new HashMap<>();
    private final Map<String, Pattern> exact = new HashMap<>();

    public SkillMatcher(SkillDictionary dictionary) {
        for (SkillDictionary.Skill skill : dictionary.skills()) {
            byKey.put(skill.key(), skill);
            if (!skill.aliases().isEmpty()) {
                folded.put(skill.key(), Text.anyOf(skill.aliases()));
            }
            if (!skill.exact().isEmpty()) {
                exact.put(skill.key(), Text.exactly(skill.exact()));
            }
        }
    }

    /** Every skill the title or the description names, and its ancestors. */
    public List<Mention> mentions(String title, String description) {
        String foldedTitle = Text.fold(title);
        String foldedDescription = Text.fold(description);
        Map<String, Mention> found = new LinkedHashMap<>();
        for (String key : byKey.keySet()) {
            Optional<String> inTitle = find(key, title, foldedTitle);
            Optional<String> inBody =
                    inTitle.isPresent() ? Optional.empty() : find(key, description, foldedDescription);
            inTitle.or(() -> inBody).ifPresent(alias -> found.put(key, new Mention(key, alias, inTitle.isPresent())));
        }
        List<Mention> withParents = new ArrayList<>(found.values());
        for (Mention mention : List.copyOf(found.values())) {
            String parent = byKey.get(mention.skill()).parent();
            while (parent != null) {
                if (!found.containsKey(parent)) {
                    Mention inherited = new Mention(parent, mention.alias(), mention.inTitle());
                    found.put(parent, inherited);
                    withParents.add(inherited);
                }
                parent = byKey.get(parent).parent();
            }
        }
        return withParents;
    }

    private Optional<String> find(String key, String written, String foldedText) {
        Pattern plain = folded.get(key);
        Optional<String> alias = plain == null ? Optional.empty() : Text.first(plain, foldedText);
        if (alias.isPresent()) {
            return alias;
        }
        Pattern asWritten = exact.get(key);
        return asWritten == null ? Optional.empty() : Text.first(asWritten, written);
    }

    /**
     * One skill a posting asks for.
     *
     * @param alias the words that found it, as evidence (ADR-0010 §2)
     */
    public record Mention(String skill, String alias, boolean inTitle) {}
}
