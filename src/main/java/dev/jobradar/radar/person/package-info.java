/**
 * People, intents, subscriptions, delivery channels and annotations. Their tables live only in the person
 * schema, so erasing a person leaves market data untouched (ADR-0015, invariant 14).
 */
package dev.jobradar.radar.person;
