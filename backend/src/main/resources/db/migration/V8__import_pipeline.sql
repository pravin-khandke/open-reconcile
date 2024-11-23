-- Import pipeline: track every attempt as its own row, keep the stored upload, and allow a retry of a failed file.
ALTER TABLE import_file
    ADD COLUMN original_name    VARCHAR(255),
    ADD COLUMN stored_path      TEXT,
    ADD COLUMN message          TEXT,
    ADD COLUMN created_at       TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    ADD COLUMN finished_at      TIMESTAMP WITH TIME ZONE,
    ADD COLUMN rows_imported    INT,
    ADD COLUMN rows_skipped     INT,
    ADD COLUMN input_profile_id BIGINT,
    ADD COLUMN currency         VARCHAR(3),
    ADD COLUMN duplicate_of     BIGINT,
    ADD COLUMN source           VARCHAR(16);

UPDATE import_file SET original_name = name, source = 'UPLOAD';
ALTER TABLE import_file ALTER COLUMN original_name SET NOT NULL;

-- A hash is unique only while a live import holds it. A DUPLICATE attempt is its own row and a FAILED
-- import can be retried with the same bytes.
DROP INDEX uq_import_file_sha256;
CREATE UNIQUE INDEX uq_import_file_sha256_live ON import_file (sha256)
    WHERE status IN ('QUEUED', 'RUNNING', 'DONE');
CREATE INDEX idx_import_file_created ON import_file (created_at DESC, id DESC);

-- Invoice numbers are looked up on every invoice import.
CREATE INDEX idx_invoice_number ON invoice (number);
-- Duplicate payment checks look payments up by these keys.
CREATE INDEX idx_payment_utr ON payment (utr) WHERE utr IS NOT NULL;
CREATE INDEX idx_payment_cheque_no ON payment (cheque_no) WHERE cheque_no IS NOT NULL;
CREATE INDEX idx_payment_reference ON payment (reference) WHERE reference IS NOT NULL;
