-- What calibrating the interpretation settled about the schema (ADR-0016 addendum of 2026-10-08).

-- A vacancy whose role or stack is unknown is shown among an intent's matches once its score reaches this, and asks
-- for a look below it; with none, it always asks for a look. Unknown still never excludes (invariant 4): the setting
-- only decides which of the two sections a reader sees it in.
ALTER TABLE person.intent ADD COLUMN unknown_matches_from integer;
