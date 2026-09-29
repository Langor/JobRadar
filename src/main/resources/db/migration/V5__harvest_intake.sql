-- What building the intake path settled about the harvest tables (docs/design/data-model.md).

-- A body larger than the configured cap is refused before it can exhaust the heap. The value mirrors
-- FetchErrorKind.BODY_TOO_LARGE, and SchemaMigrationTest inserts every constant of that enum.
ALTER TABLE harvest.fetch_attempt DROP CONSTRAINT fetch_attempt_error_kind_check;
ALTER TABLE harvest.fetch_attempt ADD CONSTRAINT fetch_attempt_error_kind_check
    CHECK (error_kind IN ('connect_timeout', 'response_timeout', 'total_timeout', 'connection_failed',
                          'rate_limited', 'server_error', 'client_error', 'body_too_large'));

-- Invariant 3 as a property of the table: only a complete listing is evidence of absence, so completeness
-- exists only where the adapter judged a listing, and a full listing is complete by definition. A 304
-- inherits the completeness of the snapshot it points at (ADR-0005, rule 1), so it may carry either.
ALTER TABLE harvest.fetch_attempt ADD CONSTRAINT fetch_attempt_completeness_fits_the_outcome CHECK (
    CASE outcome
        WHEN 'ok_full' THEN completeness IS NOT NULL AND completeness = 'complete'
        WHEN 'ok_partial' THEN completeness IS NOT NULL
                               AND completeness IN ('partial_structural', 'partial_truncated')
        WHEN 'not_modified' THEN true
        ELSE completeness IS NULL
    END);

-- Validators belong to one response, and an attempt of several pages has several. They are read from the
-- archived response headers of the page that carried them, so the attempt no longer holds a second copy.
ALTER TABLE harvest.fetch_attempt DROP COLUMN etag, DROP COLUMN last_modified;

-- The three states of RFC 9309: a file that was read, one that does not exist (4xx: everything allowed) and
-- one that could not be read (5xx or no answer: everything disallowed). Only the first has rules to keep.
ALTER TABLE harvest.robots_cache ADD COLUMN availability text NOT NULL
    CHECK (availability IN ('available', 'unavailable', 'unreachable'));
ALTER TABLE harvest.robots_cache ADD CONSTRAINT robots_cache_rules_only_when_available
    CHECK (availability = 'available' OR body = '');
