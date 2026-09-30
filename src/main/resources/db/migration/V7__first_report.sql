-- What the first report needs of the schema: the employer a posting names, a score that names every rule set it
-- was computed with, and attributes that may hold several values at once.

-- A board of many employers names the employer in each posting (ADR-0024). Kept as the posting spells it: matching
-- it to a company is entity resolution the system does not do yet.
ALTER TABLE radar.posting_content ADD COLUMN employer_name text;

-- Exclusions and terms read seniority, role family, city and employment type, which the attribute rules derive; a
-- score computed under other attribute rules is another score (ADR-0010 addendum of 2026-09-30). The table is
-- empty, so the column can be required at once.
ALTER TABLE radar.score
    ADD COLUMN attributes_version_id bigint NOT NULL,
    ADD COLUMN attributes_kind text NOT NULL GENERATED ALWAYS AS ('attribute_precedence') STORED,
    ADD FOREIGN KEY (attributes_version_id, attributes_kind) REFERENCES radar.rule_set_version (id, kind);
ALTER TABLE radar.score DROP CONSTRAINT score_posting_content_id_profile_version_id_dictionary_vers_key;
ALTER TABLE radar.score ADD CONSTRAINT score_is_one_per_rule_versions
    UNIQUE (posting_content_id, profile_version_id, dictionary_version_id, attributes_version_id);

-- The city and the country are attributes: derived by versioned rules from what the posting says, with their
-- provenance, instead of normalised columns that no version names (ADR-0018 addendum of 2026-09-30). A city is a key
-- of the places in the attribute rules and a country an ISO 3166 code, open vocabularies like the remote scope's.
ALTER TABLE radar.attribute DROP CONSTRAINT attribute_attribute_check;
ALTER TABLE radar.attribute ADD CONSTRAINT attribute_is_known CHECK (
    attribute IN ('role_family', 'role_stack', 'seniority', 'work_arrangement', 'remote_scope', 'employment_type',
                  'language_requirement', 'city', 'country'));

-- A posting may be in three cities of two countries, open to two regions and require two languages at once, and
-- every one of those values holds. Only the single-valued attributes keep one effective value per content and rules
-- version.
DROP INDEX radar.attribute_has_one_effective_value;
CREATE UNIQUE INDEX attribute_has_one_effective_value
    ON radar.attribute (posting_content_id, attribute, rules_version_id)
    WHERE is_effective AND attribute NOT IN ('city', 'country', 'remote_scope', 'language_requirement');

-- The archive compressed and bounded (ADR-0003 addendum of 2026-10-01). A career site's posting pages share almost
-- all of their bytes — measured, 98 % of a 630 KB page is its template — so each body is compressed with zstd against
-- a dictionary of its own host and media type: a body the host served earlier, stored once. The bytes a body decodes
-- to are exactly the ones received, and are still addressed by their hash; only the database can no longer check
-- that hash itself, so the archive checks it when it reads a body back.
CREATE TABLE harvest.snapshot_dictionary (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    host         text        NOT NULL,
    media_type   text        NOT NULL,
    body         bytea       NOT NULL,
    created_at   timestamptz NOT NULL
);

CREATE INDEX snapshot_dictionary_host_idx ON harvest.snapshot_dictionary (host, media_type, id);

ALTER TABLE harvest.snapshot
    ADD COLUMN codec text,
    ADD COLUMN dictionary_id bigint REFERENCES harvest.snapshot_dictionary (id),
    ADD COLUMN pruned_at timestamptz;
UPDATE harvest.snapshot SET codec = 'identity';
ALTER TABLE harvest.snapshot ALTER COLUMN codec SET NOT NULL;
ALTER TABLE harvest.snapshot ADD CONSTRAINT snapshot_codec_is_known CHECK (codec IN ('identity', 'zstd'));
ALTER TABLE harvest.snapshot ADD CONSTRAINT snapshot_dictionary_only_with_zstd
    CHECK (dictionary_id IS NULL OR codec = 'zstd');

-- byte_size stays the size of the body as received; the stored bytes are smaller once compressed.
ALTER TABLE harvest.snapshot DROP CONSTRAINT snapshot_is_addressed_by_its_body;
ALTER TABLE harvest.snapshot DROP CONSTRAINT snapshot_size_is_the_body_size;
ALTER TABLE harvest.snapshot ADD CONSTRAINT snapshot_is_addressed_by_its_body CHECK (
    body_sha256 ~ '^[0-9a-f]{64}$'
    AND (codec <> 'identity' OR body IS NULL OR body_sha256 = encode(sha256(body), 'hex')));
ALTER TABLE harvest.snapshot ADD CONSTRAINT snapshot_size_is_the_body_size
    CHECK (codec <> 'identity' OR body IS NULL OR byte_size = octet_length(body));

-- A body is kept while it is the latest answer to its request or younger than the retention window; after that only
-- its metadata stays, so the archive holds one copy of what is live instead of growing for ever. A pruned body can no
-- longer be parsed again, and says so.
ALTER TABLE harvest.snapshot ALTER COLUMN body DROP NOT NULL;
ALTER TABLE harvest.snapshot ADD CONSTRAINT snapshot_body_is_kept_or_pruned
    CHECK ((body IS NULL) = (pruned_at IS NOT NULL));

-- A compressed body does not compress again; Postgres is spared the attempt.
ALTER TABLE harvest.snapshot ALTER COLUMN body SET STORAGE EXTERNAL;
