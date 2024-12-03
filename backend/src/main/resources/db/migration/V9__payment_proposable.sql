-- Returns, reversals and debits are never proposed for matching. Duplicate checks compare a payment only
-- with payments on the same side, so a return that shares a key with its original credit is still stored.
ALTER TABLE payment ADD COLUMN proposable BOOLEAN NOT NULL DEFAULT TRUE;
UPDATE payment SET proposable = FALSE WHERE return_entry OR status = 'UNMATCHED';

DROP INDEX idx_payment_utr;
DROP INDEX idx_payment_cheque_no;
DROP INDEX idx_payment_reference;
CREATE INDEX idx_payment_utr ON payment (utr, proposable) WHERE utr IS NOT NULL;
CREATE INDEX idx_payment_cheque_no ON payment (cheque_no, proposable) WHERE cheque_no IS NOT NULL;
CREATE INDEX idx_payment_reference ON payment (reference, proposable) WHERE reference IS NOT NULL;
