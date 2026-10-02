-- A subscription is one intent delivered to one channel (ADR-0016), imported from the private intents file and found
-- again on every import by that pair, so the pair is unique. Its index also serves the lookup by intent.
ALTER TABLE person.subscription
    ADD CONSTRAINT subscription_is_one_per_intent_and_channel UNIQUE (intent_id, channel_id);
DROP INDEX person.subscription_intent_idx;
