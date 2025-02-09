-- Review: optimistic locking, who approved and when, the reviewer's decision that nothing matches, and the
-- moment a proposal was confirmed.
ALTER TABLE payment ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE payment ADD COLUMN approved_by VARCHAR(128);
ALTER TABLE payment ADD COLUMN approved_at TIMESTAMP WITH TIME ZONE;
-- UNMATCHED set by a reviewer (reopen sends it back to NEW), as opposed to the system UNMATCHED of returns,
-- debits and unreadable check pages.
ALTER TABLE payment ADD COLUMN unmatched_by_decision BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE payment ADD COLUMN unmatched_reason VARCHAR(500);

ALTER TABLE proposal ADD COLUMN confirmed_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE proposal ADD COLUMN confirmed_by VARCHAR(128);
