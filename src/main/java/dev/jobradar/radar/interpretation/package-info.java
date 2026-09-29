/**
 * Normalisation, skills, derived attributes and flags. Matching is on word boundaries and derived
 * attributes, never on substrings, and an ambiguous derivation yields unknown, which never excludes
 * (ADR-0018, invariants 4 and 12).
 */
package dev.jobradar.radar.interpretation;
