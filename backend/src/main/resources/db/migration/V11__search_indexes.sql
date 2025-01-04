-- Candidate search. Customer name trigrams (idx_customer_name_trgm), invoice number trigrams and the
-- payment narration full text index already exist from V2, so they are not repeated here.

-- Exact lookups of an invoice number ignoring case and separators such as - / and spaces.
-- The search uses exactly this expression, so keep the two in sync.
CREATE INDEX idx_invoice_number_norm ON invoice (regexp_replace(lower(number), '[^a-z0-9]', '', 'g'));

-- Date window filter on invoices that can still be paid. Most invoices are fully paid at scale, so
-- the partial indexes stay small.
CREATE INDEX idx_invoice_open_due ON invoice (due_date) WHERE remaining > 0;
CREATE INDEX idx_invoice_open_issue ON invoice (issue_date) WHERE remaining > 0;
