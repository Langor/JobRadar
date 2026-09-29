/**
 * Transport and archive, with no knowledge of what the fetched bytes mean (ADR-0001, ADR-0002). To this
 * context a source is an identifier, a host, an address and a policy, and nothing here may depend on the
 * domain (ADR-0011, rule 1).
 */
package dev.jobradar.harvest;
