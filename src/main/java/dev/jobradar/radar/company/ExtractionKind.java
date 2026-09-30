package dev.jobradar.radar.company;

/** How a board's listing is read, in descending order of leverage (ADR-0013, ADR-0021). Mirrors radar.board. */
public enum ExtractionKind {
    ATS_FEED,
    SCHEMA_ORG,
    RSS,
    EMBEDDED_JSON,
    CSS,
    SITEMAP
}
