package dev.jobradar.radar.person;

/**
 * How an intent chooses the boards it polls: by their declared scope, or only by its explicit list (ADR-0014).
 * Mirrors person.intent.source_selection.
 */
public enum SourceSelection {
    BY_SCOPE,
    EXPLICIT
}
