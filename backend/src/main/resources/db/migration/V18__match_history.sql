-- Immutable history of matching: every proposal, link, unlink, approval, reopen, expiry and unmatched
-- decision keeps a snapshot of the payments, invoices and allocations it was made from. Nothing in the
-- history is updated or deleted by the application; deleting a payment or invoice only removes the
-- lookup rows, the snapshot in payload stays.
CREATE TABLE match_history (
    id              BIGSERIAL PRIMARY KEY,
    proposal_id     BIGINT,
    event           VARCHAR(32)  NOT NULL,
    match_case      VARCHAR(16),
    confidence      NUMERIC(5, 4),
    difference      NUMERIC(19, 4),
    total_payment   NUMERIC(19, 4),
    total_allocated NUMERIC(19, 4),
    currency        VARCHAR(3),
    actor           VARCHAR(128) NOT NULL,
    source          VARCHAR(24)  NOT NULL,
    occurred_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    payload         JSONB        NOT NULL
);
CREATE INDEX idx_match_history_proposal ON match_history (proposal_id, id);
CREATE INDEX idx_match_history_event ON match_history (event, id);
CREATE INDEX idx_match_history_occurred ON match_history (occurred_at);

CREATE TABLE match_history_payment (
    history_id BIGINT NOT NULL REFERENCES match_history (id) ON DELETE CASCADE,
    payment_id BIGINT NOT NULL REFERENCES payment (id) ON DELETE CASCADE,
    PRIMARY KEY (history_id, payment_id)
);
CREATE INDEX idx_match_history_payment_payment ON match_history_payment (payment_id, history_id);

CREATE TABLE match_history_invoice (
    history_id BIGINT NOT NULL REFERENCES match_history (id) ON DELETE CASCADE,
    invoice_id BIGINT NOT NULL REFERENCES invoice (id) ON DELETE CASCADE,
    PRIMARY KEY (history_id, invoice_id)
);
CREATE INDEX idx_match_history_invoice_invoice ON match_history_invoice (invoice_id, history_id);
