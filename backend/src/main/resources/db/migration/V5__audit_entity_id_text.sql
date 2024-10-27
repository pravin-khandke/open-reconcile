-- Audited entities are not always numeric rows (settings are keyed by name).
ALTER TABLE audit_log ALTER COLUMN entity_id TYPE VARCHAR(64) USING entity_id::text;
