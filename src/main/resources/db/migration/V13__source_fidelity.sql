-- What reading the sources faithfully settled about the schema (ADR-0021 addendum of 2026-10-13).

-- The path prefixes under which a sitemap board's addresses are not posting pages, as the owner declared them. One
-- careers site lists the pages that describe its professions beside its postings, under a path that reads like a
-- posting's, and every run fetched all of them to find no posting in any. Filtering by address may only exclude
-- (invariant 5), and excluding is all this column can say.
ALTER TABLE radar.board ADD COLUMN excluded_paths text[] NOT NULL DEFAULT '{}';

-- Only a board whose listing is a sitemap chooses its posting pages by their addresses.
ALTER TABLE radar.board ADD CONSTRAINT board_excludes_paths_of_a_sitemap_only
    CHECK (cardinality(excluded_paths) = 0 OR extraction_kind = 'sitemap');
