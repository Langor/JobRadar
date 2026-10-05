-- What linking one position seen in several sources settled about the schema (ADR-0004 addendum of 2026-10-05).

-- The names an employer goes by on boards of many employers, as the owner lists them: an aggregator names a legal
-- entity, a job board a brand, and only the owner knows which of them a company's board speaks for. Matching them is
-- the linking's work, under the normalisation rules in force; the names are kept as written.
ALTER TABLE radar.company ADD COLUMN also_known_as text[] NOT NULL DEFAULT '{}';

-- An intent may leave to another intent of the same person the vacancies in the cities that intent names, unless they
-- are stated remote (ADR-0015 addendum of 2026-10-05). The reference carries the owner, as a subscription's does, so
-- it never reaches another person's intent; removing the intent it names ends the yielding, not the intent.
ALTER TABLE person.intent ADD COLUMN yields_to_intent_id bigint;
ALTER TABLE person.intent ADD CONSTRAINT intent_yields_to_its_owners_intent
    FOREIGN KEY (yields_to_intent_id, person_id) REFERENCES person.intent (id, person_id)
        ON DELETE SET NULL (yields_to_intent_id);
ALTER TABLE person.intent ADD CONSTRAINT intent_yields_to_another_intent CHECK (yields_to_intent_id <> id);
CREATE INDEX intent_yields_to_idx ON person.intent (yields_to_intent_id);
