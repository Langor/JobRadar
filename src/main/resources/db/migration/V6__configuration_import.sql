-- What importing the configuration settled about the schema (docs/design/configuration.md).

-- A source left unconnected says why: the research log as data (ADR-0014).
ALTER TABLE harvest.source ADD CONSTRAINT source_candidate_states_its_verdict
    CHECK (state <> 'candidate' OR candidate_verdict IS NOT NULL);

-- A board of many employers — a job board, a remote board — has no company. Its employer is an optional
-- attribute of each vacancy, because catching the vacancy matters more than where it was seen (ADR-0024).
ALTER TABLE radar.board ALTER COLUMN company_id DROP NOT NULL;

-- A scope row applies to the runs after the run it names; null still means from the beginning. The configuration
-- is imported between runs, when the next run's id cannot be known, but the last run's id can (ADR-0014
-- addendum of 2026-09-30). The unique constraint follows the renamed column.
ALTER TABLE radar.board_scope RENAME COLUMN effective_from_run_id TO effective_after_run_id;

-- Role family and role stack join the closed vocabularies, because scoring profiles and the market gate name
-- their values and a misspelt value would exclude silently. RoleFamily and RoleStack mirror them, and an
-- override still accepts exactly what radar.attribute accepts (ADR-0018 addendum).
ALTER TABLE radar.attribute DROP CONSTRAINT attribute_value_is_in_its_vocabulary;
ALTER TABLE radar.attribute ADD CONSTRAINT attribute_value_is_in_its_vocabulary CHECK (
    CASE attribute
        WHEN 'seniority' THEN
            value IN ('intern', 'junior', 'mid', 'senior', 'lead', 'principal', 'unknown')
        WHEN 'employment_type' THEN
            value IN ('permanent', 'fixed_term', 'b2b', 'internship', 'unknown')
        WHEN 'work_arrangement' THEN
            value IN ('onsite', 'hybrid', 'remote', 'unknown')
        WHEN 'role_family' THEN
            value IN ('backend', 'fullstack', 'frontend', 'mobile', 'data', 'qa', 'devops', 'support',
                      'management', 'other', 'unknown')
        WHEN 'role_stack' THEN
            value IN ('jvm', 'scala', 'dotnet', 'cpp', 'python', 'javascript', 'go', 'php', 'ruby', 'other',
                      'unknown')
        ELSE true
    END);

ALTER TABLE person.annotation DROP CONSTRAINT annotation_value_is_in_its_vocabulary;
ALTER TABLE person.annotation ADD CONSTRAINT annotation_value_is_in_its_vocabulary CHECK (
    CASE attribute
        WHEN 'seniority' THEN
            value IN ('intern', 'junior', 'mid', 'senior', 'lead', 'principal', 'unknown')
        WHEN 'employment_type' THEN
            value IN ('permanent', 'fixed_term', 'b2b', 'internship', 'unknown')
        WHEN 'work_arrangement' THEN
            value IN ('onsite', 'hybrid', 'remote', 'unknown')
        WHEN 'role_family' THEN
            value IN ('backend', 'fullstack', 'frontend', 'mobile', 'data', 'qa', 'devops', 'support',
                      'management', 'other', 'unknown')
        WHEN 'role_stack' THEN
            value IN ('jvm', 'scala', 'dotnet', 'cpp', 'python', 'javascript', 'go', 'php', 'ruby', 'other',
                      'unknown')
        ELSE true
    END);

-- A person is found by a key the owner chooses and never changes. An email address is a way to deliver
-- (person.delivery_channel) and, later, one of several ways to sign in; neither may be what identifies the
-- person, or replacing it would orphan their intents (ADR-0015 addendum of 2026-09-30). No person row exists
-- before this migration, so the key needs no default.
DROP INDEX person.person_email_key;
ALTER TABLE person.person DROP COLUMN email, DROP COLUMN password_hash;
ALTER TABLE person.person ADD COLUMN key text NOT NULL;
ALTER TABLE person.person ADD CONSTRAINT person_key_key UNIQUE (key);
ALTER TABLE person.person ADD CONSTRAINT person_key_is_lower_kebab CHECK (key ~ '^[a-z0-9]+(-[a-z0-9]+)*$');
