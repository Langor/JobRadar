/**
 * Notification queue, digest assembly, email and Telegram delivery (ADR-0016). Telegram delivery is an
 * outbound HTTP call that rule 4 of ADR-0011 does not yet account for; read the ADR-0011 addendum before
 * writing it.
 */
package dev.jobradar.radar.notify;
