-- Three schemas, and the separation between them is load-bearing (docs/design/data-model.md).
-- Foreign keys point person -> radar -> harvest and never back, matching the code dependencies
-- (ADR-0011, rule 2). Personal data lives only in person, so erasing a person cannot touch the
-- market or the archive (invariant 14).
CREATE SCHEMA harvest;
CREATE SCHEMA radar;
CREATE SCHEMA person;
