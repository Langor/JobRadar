/**
 * Run orchestration: the pipeline itself. Two commits per source, intake before interpretation, so a
 * failing source produces an outcome rather than an aborted run (ADR-0006).
 */
package dev.jobradar.radar.scan;
