-- What following a copy's link to the page it names settled about the schema (ADR-0026).

-- A source is declared by the configuration, or registered when a run first follows a link to a host no board is on:
-- one source per host, so its robots.txt verdict, its health and its attempts are its own and never a board's.
-- Retention treats the second kind apart: their bodies live out the window and no longer (ADR-0003 addendum of
-- 2026-10-05).
ALTER TABLE harvest.source ADD COLUMN origin text NOT NULL DEFAULT 'declared';
ALTER TABLE harvest.source ADD CONSTRAINT source_origin_check CHECK (origin IN ('declared', 'followed'));

-- The identifier a posting's own page states for it, such as a requisition number. Kept with the posting, not with a
-- content version: it identifies the posting rather than saying something of it, and its arrival must not make every
-- posting of a schema.org site a changed one. Linking reads it (ADR-0004 addendum of 2026-10-05).
ALTER TABLE radar.posting ADD COLUMN stated_identifier text;
ALTER TABLE radar.posting ADD CONSTRAINT posting_stated_identifier_not_blank CHECK (stated_identifier <> '');

-- Every targeted check of a posting's own page (ADR-0005 rule 3): what the page said, when, in which attempt. The
-- interval between checks, the "twice in a row" a weak sign of closing needs, and the coverage of followed hosts in the
-- report are read from here.
CREATE TABLE radar.posting_check (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    posting_id       bigint      NOT NULL REFERENCES radar.posting (id),
    fetch_attempt_id bigint      NOT NULL REFERENCES harvest.fetch_attempt (id),
    url              text        NOT NULL,
    checked_at       timestamptz NOT NULL,
    verdict          text        NOT NULL,
    CONSTRAINT posting_check_verdict_check CHECK (verdict IN ('described', 'present', 'absent', 'expired',
                                                              'moved_away', 'closed_text', 'refused')),
    CONSTRAINT posting_check_once_per_attempt UNIQUE (posting_id, fetch_attempt_id)
);
CREATE INDEX posting_check_posting_idx ON radar.posting_check (posting_id, checked_at);
CREATE INDEX posting_check_attempt_idx ON radar.posting_check (fetch_attempt_id);
