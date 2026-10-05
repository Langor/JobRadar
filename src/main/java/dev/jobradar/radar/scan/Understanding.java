package dev.jobradar.radar.scan;

import dev.jobradar.radar.company.Board;
import dev.jobradar.radar.interpretation.Interpretation;
import dev.jobradar.radar.interpretation.Interpretation.Attribute;
import dev.jobradar.radar.interpretation.Interpretations;
import dev.jobradar.radar.interpretation.PostingText;
import dev.jobradar.radar.interpretation.RuleSetVersionId;
import dev.jobradar.radar.posting.Content;
import dev.jobradar.radar.posting.ContentId;
import dev.jobradar.radar.posting.Postings;
import dev.jobradar.radar.scoring.Scores;
import dev.jobradar.radar.scoring.ScoringProfile;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Interprets and scores what a source showed, within that source's interpretation commit (ADR-0006): each
 * posting's latest content under the rule versions in force, and the posting's flags. Results are keyed by those
 * versions, so repeating this changes nothing, and a changed rule adds results beside the old ones (ADR-0008).
 */
@Component
public class Understanding {

    // The attributes an exclusion or the gate reads: unknown in one of them asks for a look (invariant 4).
    private static final List<Attribute> DECISIVE =
            List.of(Attribute.SENIORITY, Attribute.ROLE_FAMILY, Attribute.ROLE_STACK, Attribute.WORK_ARRANGEMENT);

    private final RulesInForce rules;
    private final Postings postings;
    private final Interpretations interpretations;
    private final Scores scores;

    public Understanding(RulesInForce rules, Postings postings, Interpretations interpretations, Scores scores) {
        this.rules = rules;
        this.postings = postings;
        this.interpretations = interpretations;
        this.scores = scores;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void understand(Board board, List<Postings.Recorded> recorded) {
        RulesInForce.Rules inForce = rules.current();
        for (Postings.Recorded posting : recorded) {
            Optional<ContentId> latest = postings.latestContent(posting.id());
            if (latest.isEmpty()) {
                continue;
            }
            Content content = postings.content(latest.get());
            Interpretation interpretation = inForce.interpreter()
                    .interpret(new PostingText(
                            content.title(),
                            content.description().orElse(""),
                            content.locations(),
                            content.country(),
                            content.fields(),
                            content.url(),
                            board.company().isEmpty()));
            interpretations.record(content.id().value(), interpretation, inForce.attributes(), inForce.dictionary());
            for (Map.Entry<RuleSetVersionId, ScoringProfile> profile :
                    inForce.profiles().entrySet()) {
                scores.record(
                        content.id(),
                        new Scores.Versions(profile.getKey(), inForce.dictionary(), inForce.attributes()),
                        inForce.scorer().score(profile.getValue(), interpretation));
            }
            interpretations.flag(posting.id().value(), flags(board, content, interpretation));
        }
    }

    private static Map<Interpretations.Flag, Map<String, String>> flags(
            Board board, Content content, Interpretation interpretation) {
        Map<Interpretations.Flag, Map<String, String>> flags = new EnumMap<>(Interpretations.Flag.class);
        if (content.publishedAt().isEmpty()) {
            flags.put(Interpretations.Flag.DATE_UNKNOWN, Map.of("reason", "the posting states no publication date"));
        }
        if (!board.declaresComplete()) {
            flags.put(Interpretations.Flag.INCOMPLETE_SOURCE, Map.of("board", board.key()));
        }
        Map<String, String> unknown = new LinkedHashMap<>();
        for (Attribute attribute : DECISIVE) {
            interpretation
                    .evidence(attribute)
                    .filter(derived -> derived.value().equals(Interpretation.UNKNOWN))
                    .ifPresent(derived ->
                            unknown.put(attribute.column(), derived.evidence().getOrDefault("reason", "unknown")));
        }
        if (interpretation.effective(Attribute.WORK_ARRANGEMENT).equals("remote")
                && interpretation.values(Attribute.REMOTE_SCOPE).contains(Interpretation.UNKNOWN)) {
            unknown.put(Attribute.REMOTE_SCOPE.column(), "remote, and nothing says from where");
        }
        if (!unknown.isEmpty()) {
            flags.put(Interpretations.Flag.NEEDS_REVIEW, unknown);
        }
        return flags;
    }
}
