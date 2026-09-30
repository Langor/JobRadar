package dev.jobradar.radar.scoring;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * One line of a score's breakdown, with the evidence that earned it: which skill through which alias, in the title
 * or the body, or which attribute (ADR-0010 §2). Caps and penalties take points away; the others add them.
 *
 * @param rule the skill or the profile's term key
 */
public record Term(Kind kind, String rule, String label, int points, Map<String, String> evidence) {

    public Term {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(label, "label");
        evidence = Map.copyOf(evidence);
        if ((kind == Kind.CAP || kind == Kind.PENALTY) ? points > 0 : points < 0) {
            throw new IllegalArgumentException(kind + " " + rule + " cannot have " + points + " points");
        }
    }

    /** Mirrors radar.score_term.kind. */
    public enum Kind {
        CORE,
        ADJACENT,
        CAP,
        BONUS,
        PENALTY;

        public String column() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
