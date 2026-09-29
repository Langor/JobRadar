/**
 * Content-addressed snapshot store: response bodies exactly as received, de-duplicated by SHA-256 and kept
 * in Postgres, so that one backup holds everything (ADR-0003).
 */
package dev.jobradar.harvest.archive;
