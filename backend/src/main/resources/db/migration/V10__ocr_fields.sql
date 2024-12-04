-- Fields filled for payments read from check images (OCR). Other rows keep nulls and false.
ALTER TABLE payment ADD COLUMN ocr_confidence JSONB;
ALTER TABLE payment ADD COLUMN source_page INT;
ALTER TABLE payment ADD COLUMN needs_manual_entry BOOLEAN NOT NULL DEFAULT FALSE;
