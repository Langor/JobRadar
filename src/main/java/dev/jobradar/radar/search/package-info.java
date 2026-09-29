/**
 * The search index as a projection: rebuilt from Postgres rather than fed by a queue, with a watermark
 * counted in runs, not timestamps (ADR-0007, invariant 10).
 */
package dev.jobradar.radar.search;
