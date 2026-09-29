/**
 * One package per provider, plus generic schema.org and RSS readers: the only place provider names may
 * appear (ADR-0011, rule 3). Adapters parse from the archive, never from a live response (invariant 2), and
 * fail loudly: unrecognised structure is a parse error, never an empty listing (invariant 11).
 */
package dev.jobradar.radar.adapter;
