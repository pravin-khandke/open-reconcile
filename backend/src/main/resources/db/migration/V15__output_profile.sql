-- Output profiles describe the file an ERP imports: format, columns in order, names, delimiter, header,
-- date format, encoding. An export batch is one written file. Nothing is exported until a person approves.
CREATE TABLE output_profile (
    id                BIGSERIAL PRIMARY KEY,
    name              VARCHAR(128) NOT NULL,
    format            VARCHAR(8)   NOT NULL CHECK (format IN ('CSV', 'XLS', 'XLSX')),
    delimiter         VARCHAR(1),
    has_header        BOOLEAN      NOT NULL,
    date_format       VARCHAR(64)  NOT NULL,
    encoding          VARCHAR(16)  NOT NULL DEFAULT 'UTF-8',
    utf8_bom          BOOLEAN      NOT NULL DEFAULT FALSE,
    decimal_separator VARCHAR(1)   NOT NULL DEFAULT '.' CHECK (decimal_separator IN ('.', ',')),
    columns           JSONB        NOT NULL
);
CREATE UNIQUE INDEX uq_output_profile_name ON output_profile (lower(name));

INSERT INTO output_profile (name, format, delimiter, has_header, date_format, encoding, utf8_bom, decimal_separator, columns)
VALUES ('Default CSV', 'CSV', ',', TRUE, 'yyyy-MM-dd', 'UTF-8', FALSE, '.',
        '[{"field":"PAYMENT_DATE","label":"Date"},{"field":"PAYMENT_REF","label":"Reference"},{"field":"CUSTOMER_REF","label":"Customer Code"},{"field":"CUSTOMER_NAME","label":"Customer"},{"field":"INVOICE_NO","label":"Invoice"},{"field":"APPLIED_AMOUNT","label":"Amount"},{"field":"CURRENCY","label":"Currency"}]'::jsonb);

CREATE TABLE export_batch (
    id              BIGSERIAL PRIMARY KEY,
    profile_id      BIGINT       NOT NULL REFERENCES output_profile (id),
    file_name       VARCHAR(255) NOT NULL,
    row_count       INTEGER      NOT NULL,
    payment_count   INTEGER      NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    created_by      VARCHAR(128) NOT NULL,
    re_export       BOOLEAN      NOT NULL DEFAULT FALSE,
    -- For a re-export: the batch whose rows were written again.
    source_batch_id BIGINT REFERENCES export_batch (id)
);

CREATE TABLE export_batch_payment (
    batch_id   BIGINT NOT NULL REFERENCES export_batch (id),
    payment_id BIGINT NOT NULL REFERENCES payment (id),
    PRIMARY KEY (batch_id, payment_id)
);
CREATE INDEX idx_export_batch_payment_payment ON export_batch_payment (payment_id);

ALTER TABLE payment ADD COLUMN exported_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE payment ADD COLUMN exported_by VARCHAR(128);
