/**
 * Per-host concurrency limit, delay and failure guard. Hand-written on purpose: the limit is keyed by host,
 * which neither the platform's annotations nor a resilience library provide without a wrapper (ADR-0019).
 */
package dev.jobradar.harvest.hostlimit;
