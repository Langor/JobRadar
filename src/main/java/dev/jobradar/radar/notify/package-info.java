/**
 * The digest of ADR-0016 and its delivery: after a run, what crossed a subscription's two thresholds is queued once
 * per vacancy (ADR-0007), and each channel gets one message per run. Telegram is reached through the one class
 * ADR-0025 allows to leave the system besides harvesting.
 */
package dev.jobradar.radar.notify;
