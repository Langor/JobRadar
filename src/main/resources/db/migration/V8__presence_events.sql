-- The four kinds of change a posting goes through (ADR-0005 rule 6, ADR-0016 point 3): it appeared, it reappeared
-- after being gone, its content changed, it disappeared. Each is derivable from the observation journal and the
-- content versions, so this table is a record kept for the delta, not a source of truth: it starts with the first run
-- after this migration, and recomputing it from the journal stays possible.
--
-- An event belongs to the attempt that showed it, and so to that attempt's run: the delta asks "what happened after
-- run N", which is counted in runs, never in timestamps (ADR-0007). Only live attempts record events; re-parsing an
-- old attempt after an adapter changed adds content versions that are not changes on the market.

-- A content version is named together with its posting, so an event cannot point at another posting's content.
ALTER TABLE radar.posting_content ADD CONSTRAINT posting_content_id_posting_id_key UNIQUE (id, posting_id);

CREATE TABLE radar.presence_event (
    id               bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    posting_id       bigint      NOT NULL REFERENCES radar.posting (id),
    fetch_attempt_id bigint      NOT NULL REFERENCES harvest.fetch_attempt (id),
    kind             text        NOT NULL CHECK (kind IN ('appeared', 'reappeared', 'changed', 'disappeared')),
    content_id       bigint,
    occurred_at      timestamptz NOT NULL,
    UNIQUE (posting_id, fetch_attempt_id, kind),
    CONSTRAINT presence_event_content_is_its_postings
        FOREIGN KEY (content_id, posting_id) REFERENCES radar.posting_content (id, posting_id),
    -- What appeared or changed is a content version; a return or a disappearance is presence alone.
    CONSTRAINT presence_event_content_fits_its_kind
        CHECK ((kind IN ('appeared', 'changed')) = (content_id IS NOT NULL))
);

CREATE INDEX presence_event_fetch_attempt_idx ON radar.presence_event (fetch_attempt_id);
