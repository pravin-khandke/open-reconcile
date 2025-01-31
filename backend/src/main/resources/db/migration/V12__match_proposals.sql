-- Match proposals made by the matching job. A proposal is a suggestion: nothing here is confirmed until a
-- person approves it. One proposal covers one payment, or several payments that together pay one invoice.
CREATE TABLE proposal (
    id          BIGSERIAL PRIMARY KEY,
    match_case  VARCHAR(16)    NOT NULL,
    difference  NUMERIC(19, 4) NOT NULL,
    confidence  NUMERIC(5, 4)  NOT NULL,
    warning     BOOLEAN        NOT NULL DEFAULT FALSE,
    -- Another active proposal allocates to one of the same invoices. Kept up to date by the job.
    contested   BOOLEAN        NOT NULL DEFAULT FALSE,
    -- Set by a reviewer who changed the proposal. The job never refreshes or deletes an edited proposal.
    edited      BOOLEAN        NOT NULL DEFAULT FALSE,
    evidence    TEXT           NOT NULL DEFAULT '',
    -- Hash of the payments and invoices the proposal was built from. A change means the proposal is stale.
    fingerprint VARCHAR(64)    NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

CREATE TABLE proposal_payment (
    proposal_id BIGINT NOT NULL REFERENCES proposal (id) ON DELETE CASCADE,
    payment_id  BIGINT NOT NULL REFERENCES payment (id) ON DELETE CASCADE,
    PRIMARY KEY (proposal_id, payment_id)
);
-- A payment belongs to one proposal at a time.
CREATE UNIQUE INDEX uq_proposal_payment_payment ON proposal_payment (payment_id);

-- Proposed allocations use status PROPOSED. Confirming a proposal moves its rows on to a confirmed status.
ALTER TABLE allocation ADD COLUMN proposal_id BIGINT REFERENCES proposal (id) ON DELETE CASCADE;
CREATE INDEX idx_allocation_proposal ON allocation (proposal_id);
