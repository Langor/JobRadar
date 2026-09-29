-- Personal data (docs/design/data-model.md), and the only place it lives (invariant 14). Tables here may
-- reference person, radar and harvest.
--
-- Erasure is one DELETE of a person row. Every cascade stays inside this schema, and nothing in radar or
-- harvest cascades from here, so erasing a person cannot touch the market or the archive (ADR-0015).

CREATE TABLE person.person (
    id            bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         text        NOT NULL,
    display_name  text        NOT NULL,
    password_hash text        NOT NULL,
    created_at    timestamptz NOT NULL
);

CREATE UNIQUE INDEX person_email_key ON person.person (lower(email));

-- The last-reviewed watermark counts runs and advances only on an explicit act (ADR-0016). The profile is
-- a rule set version in radar: weights over skills, with nothing that identifies a person once this row is
-- gone (data-model.md).
CREATE TABLE person.intent (
    id                   bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    person_id            bigint      NOT NULL REFERENCES person.person (id) ON DELETE CASCADE,
    name                 text        NOT NULL,
    criteria             jsonb       NOT NULL,
    profile_version_id   bigint      NOT NULL,
    profile_kind         text        NOT NULL GENERATED ALWAYS AS ('scoring_profile') STORED,
    freshness_days       integer     NOT NULL CHECK (freshness_days > 0),
    source_selection     text        NOT NULL CHECK (source_selection IN ('by_scope', 'explicit')),
    last_reviewed_run_id bigint      REFERENCES harvest.run (id),
    created_at           timestamptz NOT NULL,
    UNIQUE (person_id, name),
    UNIQUE (id, person_id),
    FOREIGN KEY (profile_version_id, profile_kind) REFERENCES radar.rule_set_version (id, kind)
);

-- Explicit overrides on top of scope matching (ADR-0014).
CREATE TABLE person.intent_board (
    intent_id bigint NOT NULL REFERENCES person.intent (id) ON DELETE CASCADE,
    board_id  bigint NOT NULL REFERENCES radar.board (id),
    mode      text   NOT NULL CHECK (mode IN ('included', 'excluded')),
    PRIMARY KEY (intent_id, board_id)
);

CREATE INDEX intent_board_board_idx ON person.intent_board (board_id);

CREATE TABLE person.delivery_channel (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    person_id   bigint      NOT NULL REFERENCES person.person (id) ON DELETE CASCADE,
    kind        text        NOT NULL CHECK (kind IN ('email', 'telegram')),
    address     text        NOT NULL,
    verified_at timestamptz,
    UNIQUE (person_id, kind, address),
    UNIQUE (id, person_id)
);

-- Both references carry the owner, so one person's intent can never be delivered to another person's
-- channel. Removing a channel that still has subscriptions fails rather than dropping them; erasure removes
-- both within one statement. Two thresholds, not one (ADR-0016).
CREATE TABLE person.subscription (
    id                    bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    person_id             bigint  NOT NULL,
    intent_id             bigint  NOT NULL,
    channel_id            bigint  NOT NULL,
    min_score             integer NOT NULL,
    max_age_days          integer NOT NULL CHECK (max_age_days > 0),
    mode                  text    NOT NULL CHECK (mode IN ('digest', 'immediate')),
    schedule              text,
    last_delivered_run_id bigint  REFERENCES harvest.run (id),
    active                boolean NOT NULL DEFAULT true,
    CONSTRAINT subscription_serves_its_owners_intent
        FOREIGN KEY (intent_id, person_id) REFERENCES person.intent (id, person_id) ON DELETE CASCADE,
    CONSTRAINT subscription_delivers_to_its_owners_channel
        FOREIGN KEY (channel_id, person_id) REFERENCES person.delivery_channel (id, person_id),
    CONSTRAINT subscription_digest_has_a_schedule CHECK ((mode = 'digest') = (schedule IS NOT NULL))
);

CREATE INDEX subscription_intent_idx ON person.subscription (intent_id);
CREATE INDEX subscription_channel_idx ON person.subscription (channel_id);

-- The queue for side effects that cannot be rebuilt (ADR-0007), claimed with FOR UPDATE SKIP LOCKED. One
-- event reaches every channel of an intent once, so the key is unique per subscription (ADR-0016).
-- not_before starts at created_at and moves forward on a failed attempt, so a failing message waits
-- instead of being retried in a tight loop.
CREATE TABLE person.notification (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    subscription_id bigint      NOT NULL REFERENCES person.subscription (id) ON DELETE CASCADE,
    dedup_key       text        NOT NULL,
    payload         jsonb       NOT NULL,
    state           text        NOT NULL DEFAULT 'pending' CHECK (state IN ('pending', 'sent', 'failed')),
    attempts        integer     NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error      text,
    created_at      timestamptz NOT NULL,
    not_before      timestamptz NOT NULL,
    sent_at         timestamptz,
    UNIQUE (subscription_id, dedup_key),
    CONSTRAINT notification_sent_has_a_time CHECK ((state = 'sent') = (sent_at IS NOT NULL)),
    CONSTRAINT notification_failed_was_attempted CHECK (state <> 'failed' OR attempts > 0)
);

CREATE INDEX notification_pending_idx ON person.notification (not_before) WHERE state = 'pending';

-- Human judgement, which recomputation never overwrites because recomputation writes only to radar
-- (invariant 7). A manual score term is added beside the computed score, never into it (ADR-0010); an
-- attribute override outranks every derived value (ADR-0018 and its addendum) and uses the same closed
-- vocabularies as radar.attribute.
CREATE TABLE person.annotation (
    id         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    person_id  bigint      NOT NULL REFERENCES person.person (id) ON DELETE CASCADE,
    posting_id bigint      NOT NULL REFERENCES radar.posting (id),
    kind       text        NOT NULL CHECK (kind IN ('score_term', 'attribute_override', 'note')),
    attribute  text        CHECK (attribute IN ('role_family', 'role_stack', 'seniority', 'work_arrangement',
                                                'remote_scope', 'employment_type', 'language_requirement')),
    value      text,
    points     integer,
    reason     text,
    created_at timestamptz NOT NULL,
    CONSTRAINT annotation_override_names_an_attribute CHECK ((kind = 'attribute_override') = (attribute IS NOT NULL)),
    CONSTRAINT annotation_score_term_has_points CHECK ((kind = 'score_term') = (points IS NOT NULL)),
    CONSTRAINT annotation_score_term_has_a_reason CHECK (kind <> 'score_term' OR reason IS NOT NULL),
    CONSTRAINT annotation_has_a_value_unless_a_score_term CHECK ((kind = 'score_term') = (value IS NULL)),
    CONSTRAINT annotation_value_is_in_its_vocabulary CHECK (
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

CREATE INDEX annotation_person_idx ON person.annotation (person_id);
CREATE INDEX annotation_posting_idx ON person.annotation (posting_id);
