package dev.jobradar.radar.scoring;

import java.util.List;
import java.util.Optional;

/**
 * A content version's standing under one profile: excluded, with the reason, or scored, with the terms that add up
 * to the total. An excluded score has no total, and a scored one no reason (score_exclusion_has_a_reason).
 */
public record Score(Optional<String> exclusion, List<Term> terms) {

    public Score {
        terms = List.copyOf(terms);
        if (exclusion.isPresent() && !terms.isEmpty()) {
            throw new IllegalArgumentException("An excluded score has no terms");
        }
    }

    public static Score excluded(String reason) {
        return new Score(Optional.of(reason), List.of());
    }

    public static Score scored(List<Term> terms) {
        return new Score(Optional.empty(), terms);
    }

    public boolean excluded() {
        return exclusion.isPresent();
    }

    public int total() {
        return terms.stream().mapToInt(Term::points).sum();
    }
}
