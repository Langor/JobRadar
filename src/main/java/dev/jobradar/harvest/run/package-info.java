/**
 * Run lifecycle, fetch attempts and their outcomes. A run is an entity rather than a transaction, and its
 * counters are derived from per-source rows, never incremented in place (ADR-0006).
 */
package dev.jobradar.harvest.run;
