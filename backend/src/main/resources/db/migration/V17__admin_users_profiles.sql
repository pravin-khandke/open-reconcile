-- Admin APIs: case-insensitive unique usernames, session versions, display name, profile versions.

-- Existing user names are trimmed and lowercased. When two rows only differ by case, the lower id keeps the name,
-- the others get '-<id>' appended and are disabled, so nobody inherits an account by accident. A two step update
-- avoids a transient clash with the old unique constraint.
CREATE TEMP TABLE user_rename ON COMMIT DROP AS
SELECT id,
       lower(btrim(username)) AS norm,
       row_number() OVER (PARTITION BY lower(btrim(username)) ORDER BY id) AS rn
FROM app_user;
UPDATE app_user SET username = '~rename~' || id;
UPDATE app_user u
SET username = CASE WHEN r.rn = 1 THEN r.norm ELSE r.norm || '-' || u.id END,
    enabled  = u.enabled AND r.rn = 1
FROM user_rename r
WHERE r.id = u.id;
CREATE UNIQUE INDEX uq_app_user_username_lower ON app_user (lower(username));

ALTER TABLE app_user ADD COLUMN display_name VARCHAR(128);
-- Bumped when the role changes, the user is disabled or the password is reset: older sessions stop working.
ALTER TABLE app_user ADD COLUMN session_version INTEGER NOT NULL DEFAULT 0;

-- Input profile names are unique ignoring case (as output profile names already are). Later duplicates get the id appended.
UPDATE input_profile p
SET name = left(p.name, 100) || ' (' || p.id || ')'
WHERE EXISTS (SELECT 1 FROM input_profile q WHERE lower(q.name) = lower(p.name) AND q.id < p.id);
CREATE UNIQUE INDEX uq_input_profile_name_lower ON input_profile (lower(name));

-- Optimistic concurrency: every change bumps the version, an update must carry the version it read.
ALTER TABLE input_profile ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE output_profile ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
