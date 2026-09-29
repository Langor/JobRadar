-- The market (docs/design/data-model.md). Tables here may reference radar and harvest, never person.
--
-- A reference to a rule set carries the kind it expects as a stored constant, and the foreign key covers
-- both columns. A score computed with a profile id where the dictionary id belongs would otherwise be
-- accepted, and comparability rests on every result naming the right versions (ADR-0008).

-- Every versioned rule set in one table, registered on startup by the hash of its content (ADR-0008).
CREATE TABLE radar.rule_set_version (
    id            bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind          text        NOT NULL
                              CHECK (kind IN ('dictionary', 'normalisation', 'scoring_profile', 'market_gate',
                                              'attribute_precedence')),
    content_hash  text        NOT NULL,
    content       jsonb       NOT NULL,
    registered_at timestamptz NOT NULL,
    UNIQUE (kind, content_hash),
    UNIQUE (id, kind),
    CONSTRAINT rule_set_version_hash_is_sha256 CHECK (content_hash ~ '^[0-9a-f]{64}$')
);

-- Renaming is a display change, never an identity change (ADR-0004); the import never deletes (ADR-0009).
CREATE TABLE radar.company (
    id                  bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    canonical_key       text        NOT NULL UNIQUE,
    display_name        text        NOT NULL,
    normalised_name     text        NOT NULL,
    country             text        CHECK (country ~ '^[A-Z]{2}$'),
    careers_url         text,
    sector              text,
    informational_flags jsonb       NOT NULL DEFAULT '{}',
    state               text        NOT NULL CHECK (state IN ('unresolved', 'active', 'board_closed')),
    created_at          timestamptz NOT NULL
);

-- The domain view of a harvest source. The provider is left unconstrained: a board of a known kind is added
-- as data alone (ADR-0014, tier 1). A slug is never guessed (invariant 13), so a board that discovery
-- accepted or proposed keeps the evidence it was accepted or proposed on (ADR-0009).
CREATE TABLE radar.board (
    id                 bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id         bigint  NOT NULL REFERENCES radar.company (id),
    harvest_source_id  bigint  NOT NULL UNIQUE REFERENCES harvest.source (id),
    extraction_kind    text    NOT NULL
                               CHECK (extraction_kind IN ('ats_feed', 'schema_org', 'rss', 'embedded_json', 'css',
                                                          'sitemap')),
    provider           text,
    slug               text,
    declares_complete  boolean NOT NULL,
    discovery_state    text    NOT NULL
                               CHECK (discovery_state IN ('auto_confirmed', 'proposal', 'confirmed', 'rejected')),
    discovery_evidence jsonb,
    CONSTRAINT board_feed_names_its_provider
        CHECK (extraction_kind <> 'ats_feed' OR (provider IS NOT NULL AND slug IS NOT NULL)),
    CONSTRAINT board_discovery_keeps_its_evidence
        CHECK (discovery_state NOT IN ('auto_confirmed', 'proposal') OR discovery_evidence IS NOT NULL)
);

CREATE INDEX board_company_idx ON radar.board (company_id);

-- What a board claims to cover, as a history: absence recorded under one scope cannot be reinterpreted
-- under another, and the archive holds bytes, not coverage claims (ADR-0014 and its addendum). A row applies
-- from its run onwards; a null run means from the beginning. A null restriction covers everything on that
-- axis, which is why an empty one is refused: it would read as covering nothing.
CREATE TABLE radar.board_scope (
    id                    bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    board_id              bigint      NOT NULL REFERENCES radar.board (id),
    effective_from_run_id bigint      REFERENCES harvest.run (id),
    countries             text[],
    work_arrangements     text[]      CHECK (work_arrangements <@ ARRAY['onsite', 'hybrid', 'remote']),
    role_families         text[],
    languages             text[],
    declared_at           timestamptz NOT NULL,
    CONSTRAINT board_scope_changes_once_per_run UNIQUE NULLS NOT DISTINCT (board_id, effective_from_run_id),
    CONSTRAINT board_scope_restrictions_are_not_empty
        CHECK (cardinality(countries) > 0 AND cardinality(work_arrangements) > 0
               AND cardinality(role_families) > 0 AND cardinality(languages) > 0)
);

-- The vacancy as the reader thinks of it, assembled from its postings (ADR-0004).
CREATE TABLE radar.vacancy_group (
    id         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    created_at timestamptz NOT NULL
);

-- Identity is (board, external id) and nothing else (ADR-0004). The group arrives with the posting, so no
-- posting is ever outside the search index for want of one. Presence is a cached projection (ADR-0005):
-- the absence threshold lives in configuration and a targeted check can end a posting at any streak, so the
-- streak is deliberately not tied to the state.
CREATE TABLE radar.posting (
    id                       bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    board_id                 bigint      NOT NULL REFERENCES radar.board (id),
    external_id              text        NOT NULL,
    vacancy_group_id         bigint      NOT NULL REFERENCES radar.vacancy_group (id),
    similarity_key           text,
    normalisation_version_id bigint,
    normalisation_kind       text        NOT NULL GENERATED ALWAYS AS ('normalisation') STORED,
    first_observed_run_id    bigint      NOT NULL REFERENCES harvest.run (id),
    presence_state           text        NOT NULL DEFAULT 'active' CHECK (presence_state IN ('active', 'gone')),
    missing_streak           integer     NOT NULL DEFAULT 0 CHECK (missing_streak >= 0),
    last_confirmed_at        timestamptz NOT NULL,
    gone_at                  timestamptz,
    index_lastmod            timestamptz,
    UNIQUE (board_id, external_id),
    FOREIGN KEY (normalisation_version_id, normalisation_kind) REFERENCES radar.rule_set_version (id, kind),
    CONSTRAINT posting_similarity_key_has_its_rules
        CHECK ((similarity_key IS NULL) = (normalisation_version_id IS NULL)),
    CONSTRAINT posting_gone_has_a_date CHECK ((presence_state = 'gone') = (gone_at IS NOT NULL)),
    CONSTRAINT posting_gone_after_last_confirmed CHECK (gone_at >= last_confirmed_at)
);

CREATE INDEX posting_vacancy_group_idx ON radar.posting (vacancy_group_id);
CREATE INDEX posting_similarity_key_idx ON radar.posting (similarity_key);
CREATE INDEX posting_first_observed_run_idx ON radar.posting (first_observed_run_id);

-- A recorded fact, not a consequence of current rules, so changing normalisation does not dissolve it
-- (ADR-0008).
CREATE TABLE radar.posting_link (
    from_posting_id bigint      NOT NULL REFERENCES radar.posting (id),
    to_posting_id   bigint      NOT NULL REFERENCES radar.posting (id),
    kind            text        NOT NULL CHECK (kind IN ('continuation', 'cross_source')),
    evidence        jsonb       NOT NULL,
    created_at      timestamptz NOT NULL,
    PRIMARY KEY (from_posting_id, to_posting_id, kind),
    CONSTRAINT posting_link_joins_two_postings CHECK (from_posting_id <> to_posting_id)
);

CREATE INDEX posting_link_to_posting_idx ON radar.posting_link (to_posting_id);

-- One version per real change. Content is always parsed from a stored snapshot, never from a live response
-- (invariant 2), and observed_at is the snapshot's time rather than the time of processing (ADR-0003).
CREATE TABLE radar.posting_content (
    id                      bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    posting_id              bigint      NOT NULL REFERENCES radar.posting (id),
    fingerprint             text        NOT NULL,
    snapshot_id             bigint      NOT NULL REFERENCES harvest.snapshot (id),
    observed_at             timestamptz NOT NULL,
    title                   text        NOT NULL,
    title_normalised        text,
    city_raw                text,
    city_normalised         text,
    country                 text        CHECK (country ~ '^[A-Z]{2}$'),
    url                     text,
    published_at            timestamptz,
    published_at_provenance text        CHECK (published_at_provenance IN ('provider_field', 'markup', 'estimated')),
    description             text,
    language                text,
    parsed_item             jsonb       NOT NULL,
    UNIQUE (posting_id, fingerprint),
    CONSTRAINT posting_content_date_has_a_provenance
        CHECK ((published_at IS NULL) = (published_at_provenance IS NULL))
);

CREATE INDEX posting_content_snapshot_idx ON radar.posting_content (snapshot_id);

-- Only presence is recorded; absence is derived from complete attempts that have no row here (ADR-0005).
CREATE TABLE radar.observation (
    posting_id       bigint      NOT NULL REFERENCES radar.posting (id),
    fetch_attempt_id bigint      NOT NULL REFERENCES harvest.fetch_attempt (id),
    observed_at      timestamptz NOT NULL,
    PRIMARY KEY (posting_id, fetch_attempt_id)
);

CREATE INDEX observation_fetch_attempt_idx ON radar.observation (fetch_attempt_id);

-- Several rows per attribute, so conflicts stay visible (ADR-0018). Human overrides are not here: they are
-- authored, so they live in person.annotation, where recomputation cannot reach them (invariant 7, ADR-0018
-- addendum). The three closed vocabularies include unknown, which never excludes (invariant 4); a lead
-- covers staff, a principal covers architect. Results of earlier rule versions are kept (ADR-0008), so
-- each version has its own effective value.
CREATE TABLE radar.attribute (
    id                 bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    posting_content_id bigint  NOT NULL REFERENCES radar.posting_content (id),
    attribute          text    NOT NULL
                               CHECK (attribute IN ('role_family', 'role_stack', 'seniority', 'work_arrangement',
                                                    'remote_scope', 'employment_type', 'language_requirement')),
    value              text    NOT NULL,
    provenance         text    NOT NULL CHECK (provenance IN ('provider_field', 'markup', 'text_inference')),
    confidence         text    NOT NULL CHECK (confidence IN ('high', 'low')),
    evidence           jsonb   NOT NULL,
    rules_version_id   bigint  NOT NULL,
    rules_kind         text    NOT NULL GENERATED ALWAYS AS ('attribute_precedence') STORED,
    is_effective       boolean NOT NULL,
    UNIQUE (posting_content_id, attribute, rules_version_id, provenance, value),
    FOREIGN KEY (rules_version_id, rules_kind) REFERENCES radar.rule_set_version (id, kind),
    CONSTRAINT attribute_value_is_in_its_vocabulary CHECK (
        CASE attribute
            WHEN 'seniority' THEN
                value IN ('intern', 'junior', 'mid', 'senior', 'lead', 'principal', 'unknown')
            WHEN 'employment_type' THEN
                value IN ('permanent', 'fixed_term', 'b2b', 'internship', 'unknown')
            WHEN 'work_arrangement' THEN
                value IN ('onsite', 'hybrid', 'remote', 'unknown')
            ELSE true
        END)
);

CREATE UNIQUE INDEX attribute_has_one_effective_value
    ON radar.attribute (posting_content_id, attribute, rules_version_id) WHERE is_effective;

-- One row per skill per content version however many times it occurs; parents are materialised too, and
-- matched_alias is the evidence (ADR-0017).
CREATE TABLE radar.skill_mention (
    posting_content_id    bigint  NOT NULL REFERENCES radar.posting_content (id),
    dictionary_version_id bigint  NOT NULL,
    dictionary_kind       text    NOT NULL GENERATED ALWAYS AS ('dictionary') STORED,
    skill_key             text    NOT NULL,
    matched_alias         text    NOT NULL,
    in_title              boolean NOT NULL,
    PRIMARY KEY (posting_content_id, dictionary_version_id, skill_key),
    FOREIGN KEY (dictionary_version_id, dictionary_kind) REFERENCES radar.rule_set_version (id, kind)
);

-- A score is a function of the content version, the profile version and the dictionary version, and of
-- nothing else (invariant 6): no person, no presence. Two intents on one profile version share it.
CREATE TABLE radar.score (
    id                    bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    posting_content_id    bigint      NOT NULL REFERENCES radar.posting_content (id),
    profile_version_id    bigint      NOT NULL,
    profile_kind          text        NOT NULL GENERATED ALWAYS AS ('scoring_profile') STORED,
    dictionary_version_id bigint      NOT NULL,
    dictionary_kind       text        NOT NULL GENERATED ALWAYS AS ('dictionary') STORED,
    outcome               text        NOT NULL CHECK (outcome IN ('scored', 'excluded')),
    exclusion_reason      text,
    total                 integer,
    computed_at           timestamptz NOT NULL,
    UNIQUE (posting_content_id, profile_version_id, dictionary_version_id),
    FOREIGN KEY (profile_version_id, profile_kind) REFERENCES radar.rule_set_version (id, kind),
    FOREIGN KEY (dictionary_version_id, dictionary_kind) REFERENCES radar.rule_set_version (id, kind),
    CONSTRAINT score_exclusion_has_a_reason CHECK ((outcome = 'excluded') = (exclusion_reason IS NOT NULL)),
    CONSTRAINT score_total_only_when_scored CHECK ((outcome = 'scored') = (total IS NOT NULL))
);

-- The cap is a visible term that takes points away: "nine adjacent found, six counted" (ADR-0010).
CREATE TABLE radar.score_term (
    id       bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    score_id bigint  NOT NULL REFERENCES radar.score (id),
    kind     text    NOT NULL CHECK (kind IN ('core', 'adjacent', 'cap', 'bonus', 'penalty')),
    rule_key text    NOT NULL,
    label    text    NOT NULL,
    points   integer NOT NULL,
    evidence jsonb   NOT NULL,
    CONSTRAINT score_term_sign_follows_kind
        CHECK (CASE WHEN kind IN ('cap', 'penalty') THEN points <= 0 ELSE points >= 0 END)
);

CREATE INDEX score_term_score_idx ON radar.score_term (score_id);

-- A current projection like presence, recomputed wholesale; its versioned inputs carry their own versions.
CREATE TABLE radar.posting_flag (
    posting_id  bigint      NOT NULL REFERENCES radar.posting (id),
    flag        text        NOT NULL
                            CHECK (flag IN ('evergreen', 'incomplete_source', 'date_unknown', 'needs_review')),
    reasons     jsonb       NOT NULL,
    computed_at timestamptz NOT NULL,
    PRIMARY KEY (posting_id, flag)
);

-- A saved slice. Two are comparable only when both version ids match (ADR-0017). Flow covers a period;
-- stock is taken at one date, stored as a period of one day.
CREATE TABLE radar.market_snapshot (
    id                    bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    filters               jsonb       NOT NULL,
    mode                  text        NOT NULL CHECK (mode IN ('flow', 'stock')),
    period_from           date        NOT NULL,
    period_to             date        NOT NULL,
    gate_version_id       bigint      NOT NULL,
    gate_kind             text        NOT NULL GENERATED ALWAYS AS ('market_gate') STORED,
    dictionary_version_id bigint      NOT NULL,
    dictionary_kind       text        NOT NULL GENERATED ALWAYS AS ('dictionary') STORED,
    result                jsonb       NOT NULL,
    computed_at           timestamptz NOT NULL,
    FOREIGN KEY (gate_version_id, gate_kind) REFERENCES radar.rule_set_version (id, kind),
    FOREIGN KEY (dictionary_version_id, dictionary_kind) REFERENCES radar.rule_set_version (id, kind),
    CONSTRAINT market_snapshot_period_fits_its_mode
        CHECK (CASE mode WHEN 'stock' THEN period_from = period_to ELSE period_from <= period_to END)
);

-- The watermark counts runs, never timestamps (invariant 10, ADR-0007). Null until the first indexing.
CREATE TABLE radar.projection_state (
    name                text        PRIMARY KEY CHECK (name IN ('search_index')),
    last_indexed_run_id bigint      REFERENCES harvest.run (id),
    updated_at          timestamptz NOT NULL
);
