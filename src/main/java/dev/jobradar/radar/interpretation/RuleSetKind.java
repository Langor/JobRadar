package dev.jobradar.radar.interpretation;

/**
 * The versioned rule sets of ADR-0008 and ADR-0017, one registration mechanism for all. Mirrors
 * radar.rule_set_version.
 */
public enum RuleSetKind {
    DICTIONARY,
    NORMALISATION,
    SCORING_PROFILE,
    MARKET_GATE,
    ATTRIBUTE_PRECEDENCE
}
