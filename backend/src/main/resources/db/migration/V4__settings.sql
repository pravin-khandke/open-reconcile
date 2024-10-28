CREATE TABLE setting (
    setting_key   VARCHAR(64) PRIMARY KEY,
    setting_value TEXT NOT NULL,
    updated_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_by    VARCHAR(128) NOT NULL
);
