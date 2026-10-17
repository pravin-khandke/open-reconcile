-- Audit runs over the match history. Deterministic rules always run without AI; the AI audit is an
-- optional second pass. Findings never change a payment or a match: a person acknowledges or dismisses them.
CREATE TABLE match_audit_run (
    id                     BIGSERIAL PRIMARY KEY,
    trigger_type           VARCHAR(32)  NOT NULL,
    requested_by           VARCHAR(128) NOT NULL,
    started_at             TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    finished_at            TIMESTAMP WITH TIME ZONE,
    records_scanned        INTEGER      NOT NULL DEFAULT 0,
    deterministic_findings INTEGER      NOT NULL DEFAULT 0,
    ai_findings            INTEGER      NOT NULL DEFAULT 0,
    ai_status              VARCHAR(16)  NOT NULL DEFAULT 'SKIPPED',
    ai_model               VARCHAR(128),
    ai_message             TEXT
);
CREATE INDEX idx_match_audit_run_started ON match_audit_run (started_at DESC, id DESC);

CREATE TABLE match_audit_finding (
    id              BIGSERIAL PRIMARY KEY,
    run_id          BIGINT       NOT NULL REFERENCES match_audit_run (id) ON DELETE CASCADE,
    source          VARCHAR(16)  NOT NULL CHECK (source IN ('DETERMINISTIC', 'AI')),
    rule_code       VARCHAR(64)  NOT NULL,
    severity        VARCHAR(16)  NOT NULL CHECK (severity IN ('INFO', 'WARNING', 'CRITICAL')),
    history_id      BIGINT REFERENCES match_history (id) ON DELETE SET NULL,
    proposal_id     BIGINT,
    payment_id      BIGINT,
    invoice_id      BIGINT,
    title           VARCHAR(255) NOT NULL,
    detail          TEXT         NOT NULL,
    evidence        JSONB,
    finding_key     VARCHAR(64)  NOT NULL UNIQUE,
    discriminator   VARCHAR(128),
    status          VARCHAR(16)  NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'DISMISSED')),
    times_seen      INTEGER      NOT NULL DEFAULT 1,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_seen_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    resolved_by     VARCHAR(128),
    resolved_at     TIMESTAMP WITH TIME ZONE,
    resolution_note VARCHAR(500)
);
CREATE INDEX idx_match_audit_finding_run ON match_audit_finding (run_id);
CREATE INDEX idx_match_audit_finding_status ON match_audit_finding (status, severity, id);
CREATE INDEX idx_match_audit_finding_history ON match_audit_finding (history_id);
CREATE INDEX idx_match_audit_finding_payment ON match_audit_finding (payment_id);
