-- Transport and archive (docs/design/data-model.md). Nothing here may reference radar or person.
--
-- Enumerations are text with CHECK constraints rather than enum types: a Postgres enum cannot lose a
-- value without being recreated, while a CHECK constraint is replaced in one statement.
-- Timestamps have no defaults, because time comes from the application's injected clock (invariant 9).

CREATE TABLE harvest.source (
    id                   bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    key                  text        NOT NULL UNIQUE,
    host                 text        NOT NULL,
    base_url             text        NOT NULL,
    politeness_delay_ms  integer     NOT NULL CHECK (politeness_delay_ms >= 0),
    max_concurrency      integer     NOT NULL CHECK (max_concurrency > 0),
    robots_state         text        NOT NULL DEFAULT 'unknown'
                                     CHECK (robots_state IN ('allowed', 'blocked', 'unknown')),
    robots_checked_at    timestamptz,
    state                text        NOT NULL
                                     CHECK (state IN ('candidate', 'active', 'disabled',
                                                      'blocked_by_robots', 'closed')),
    candidate_verdict    text,
    terms_of_use         text,
    last_success_at      timestamptz,
    consecutive_failures integer     NOT NULL DEFAULT 0 CHECK (consecutive_failures >= 0)
);

-- Counters are deliberately absent: they are derived from per-source rows (ADR-0006).
CREATE TABLE harvest.run (
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    trigger        text        NOT NULL CHECK (trigger IN ('schedule', 'manual')),
    started_at     timestamptz NOT NULL,
    finished_at    timestamptz,
    status         text        NOT NULL
                               CHECK (status IN ('running', 'completed', 'completed_with_errors',
                                                 'failed', 'abandoned')),
    correlation_id uuid        NOT NULL UNIQUE,
    CONSTRAINT run_is_finished_unless_running CHECK ((status = 'running') = (finished_at IS NULL)),
    CONSTRAINT run_finishes_after_it_starts CHECK (finished_at IS NULL OR finished_at >= started_at)
);

-- One attempt to read one source in one run. Outcome and completeness stay empty until the adapter has
-- judged the listing, because ok_full, ok_partial and parse_error are its verdicts, not the transport's
-- (ADR-0005, ADR-0022). error_kind holds FetchErrorKind names in lower case.
CREATE TABLE harvest.fetch_attempt (
    id            bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id        bigint  NOT NULL REFERENCES harvest.run (id),
    source_id     bigint  NOT NULL REFERENCES harvest.source (id),
    url           text    NOT NULL,
    outcome       text    CHECK (outcome IN ('ok_full', 'ok_partial', 'not_modified', 'not_found',
                                             'blocked_by_robots', 'transient_error', 'parse_error',
                                             'skipped')),
    completeness  text    CHECK (completeness IN ('complete', 'partial_structural', 'partial_truncated')),
    http_status   integer CHECK (http_status BETWEEN 100 AND 599),
    error_kind    text    CHECK (error_kind IN ('connect_timeout', 'response_timeout', 'total_timeout',
                                                'connection_failed', 'rate_limited', 'server_error',
                                                'client_error')),
    error_message text,
    duration_ms   bigint  CHECK (duration_ms >= 0),
    etag          text,
    last_modified text,
    UNIQUE (run_id, source_id)
);

CREATE INDEX fetch_attempt_source_idx ON harvest.fetch_attempt (source_id);

-- Bodies exactly as received, addressed by their SHA-256 (ADR-0003). The CHECK makes content addressing
-- a property of the table rather than a convention of whichever code writes to it.
CREATE TABLE harvest.snapshot (
    id               bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    body_sha256      text        NOT NULL UNIQUE,
    body             bytea       NOT NULL,
    byte_size        integer     NOT NULL,
    content_type     text,
    declared_charset text,
    created_at       timestamptz NOT NULL,
    CONSTRAINT snapshot_is_addressed_by_its_body CHECK (body_sha256 = encode(sha256(body), 'hex')),
    CONSTRAINT snapshot_size_is_the_body_size CHECK (byte_size = octet_length(body))
);

-- One HTTP exchange within an attempt. Method and request body are archived with the response, because a
-- page queried by POST cannot be replayed without the body that produced it (ADR-0022). A 304 points at
-- the previous snapshot (ADR-0003).
CREATE TABLE harvest.fetch_page (
    fetch_attempt_id bigint      NOT NULL REFERENCES harvest.fetch_attempt (id),
    page_no          integer     NOT NULL CHECK (page_no >= 0),
    snapshot_id      bigint      REFERENCES harvest.snapshot (id),
    url              text        NOT NULL,
    method           text        NOT NULL CHECK (method IN ('GET', 'POST')),
    request_body     bytea,
    http_status      integer     NOT NULL CHECK (http_status BETWEEN 100 AND 599),
    response_headers jsonb       NOT NULL,
    requested_at     timestamptz NOT NULL,
    received_at      timestamptz NOT NULL,
    PRIMARY KEY (fetch_attempt_id, page_no),
    CONSTRAINT fetch_page_body_only_with_post CHECK (method = 'POST' OR request_body IS NULL),
    CONSTRAINT fetch_page_success_has_a_snapshot
        CHECK (snapshot_id IS NOT NULL OR NOT (http_status BETWEEN 200 AND 299 OR http_status = 304)),
    CONSTRAINT fetch_page_received_after_requested CHECK (received_at >= requested_at)
);

CREATE INDEX fetch_page_snapshot_idx ON harvest.fetch_page (snapshot_id);

CREATE TABLE harvest.robots_cache (
    host       text        PRIMARY KEY,
    body       text        NOT NULL,
    fetched_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    CONSTRAINT robots_cache_expires_after_fetch CHECK (expires_at > fetched_at)
);

-- The standard ShedLock table, unchanged, so the library needs no mapping (ADR-0006).
CREATE TABLE harvest.shedlock (
    name       varchar(64)  NOT NULL PRIMARY KEY,
    lock_until timestamp    NOT NULL,
    locked_at  timestamp    NOT NULL,
    locked_by  varchar(255) NOT NULL
);
