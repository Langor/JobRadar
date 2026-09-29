/**
 * The source registry: pollable addresses, their politeness policy and their health across runs. Health
 * lives in Postgres rather than in library memory, because "this source is broken" has to survive a restart
 * (ADR-0014, ADR-0019).
 */
package dev.jobradar.harvest.source;
