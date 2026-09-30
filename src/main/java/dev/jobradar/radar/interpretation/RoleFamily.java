package dev.jobradar.radar.interpretation;

/**
 * What kind of role a posting is. Closed because scoring profiles and the market gate name these values, and
 * a misspelt family in a rule set would exclude everything without a word. Mirrors radar.attribute.
 */
public enum RoleFamily {
    BACKEND,
    FULLSTACK,
    FRONTEND,
    MOBILE,
    DATA,
    QA,
    DEVOPS,
    SUPPORT,
    MANAGEMENT,
    OTHER,
    UNKNOWN
}
