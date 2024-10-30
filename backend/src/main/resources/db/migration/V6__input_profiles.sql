CREATE TABLE input_profile (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(128) NOT NULL UNIQUE,
    kind        VARCHAR(32)  NOT NULL CHECK (kind IN ('CUSTOMERS', 'INVOICES', 'BANK_STATEMENT')),
    format      VARCHAR(8)   NOT NULL CHECK (format IN ('CSV', 'XLS', 'XLSX')),
    delimiter   VARCHAR(1),
    has_header  BOOLEAN      NOT NULL,
    date_format VARCHAR(64)  NOT NULL,
    column_map  JSONB        NOT NULL
);
