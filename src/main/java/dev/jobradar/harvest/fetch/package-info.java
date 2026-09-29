/**
 * The only package that reaches the network (invariant 1, ADR-0011 rule 4). It turns a request descriptor
 * into an exchange with three explicit timeouts, retries only what the source declares retryable, handles
 * conditional requests, and hands back a reference to the archived body rather than the body itself
 * (ADR-0022).
 */
package dev.jobradar.harvest.fetch;
