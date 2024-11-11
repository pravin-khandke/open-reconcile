CREATE TABLE plugin_state (
    plugin_id  VARCHAR(128) PRIMARY KEY,
    enabled    BOOLEAN      NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL
);
