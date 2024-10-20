CREATE TABLE customer (
    id           BIGSERIAL PRIMARY KEY,
    external_ref VARCHAR(64)  NOT NULL UNIQUE,
    name         VARCHAR(255) NOT NULL
);

CREATE TABLE invoice (
    id          BIGSERIAL PRIMARY KEY,
    customer_id BIGINT         NOT NULL REFERENCES customer (id),
    number      VARCHAR(64)    NOT NULL,
    amount      NUMERIC(19, 4) NOT NULL,
    currency    VARCHAR(3)     NOT NULL,
    issue_date  DATE           NOT NULL,
    due_date    DATE           NOT NULL,
    remaining   NUMERIC(19, 4) NOT NULL
);
CREATE INDEX idx_invoice_customer ON invoice (customer_id);

CREATE TABLE import_file (
    id     BIGSERIAL PRIMARY KEY,
    name   VARCHAR(255) NOT NULL,
    sha256 VARCHAR(64)  NOT NULL,
    kind   VARCHAR(32)  NOT NULL,
    status VARCHAR(32)  NOT NULL
);
CREATE UNIQUE INDEX uq_import_file_sha256 ON import_file (sha256);

CREATE TABLE payment (
    id             BIGSERIAL PRIMARY KEY,
    source         VARCHAR(16)    NOT NULL,
    amount         NUMERIC(19, 4) NOT NULL,
    currency       VARCHAR(3)     NOT NULL,
    date           DATE           NOT NULL,
    reference      VARCHAR(255),
    utr            VARCHAR(64),
    cheque_no      VARCHAR(32),
    narration      TEXT,
    payer          VARCHAR(255),
    status         VARCHAR(16)    NOT NULL,
    return_entry   BOOLEAN        NOT NULL DEFAULT FALSE,
    import_file_id BIGINT REFERENCES import_file (id)
);
CREATE INDEX idx_payment_status ON payment (status);
CREATE INDEX idx_payment_import_file ON payment (import_file_id);

CREATE TABLE allocation (
    id         BIGSERIAL PRIMARY KEY,
    payment_id BIGINT         NOT NULL REFERENCES payment (id),
    invoice_id BIGINT         NOT NULL REFERENCES invoice (id),
    amount     NUMERIC(19, 4) NOT NULL,
    status     VARCHAR(16)    NOT NULL
);
CREATE INDEX idx_allocation_payment ON allocation (payment_id);
CREATE INDEX idx_allocation_invoice ON allocation (invoice_id);

CREATE TABLE audit_log (
    id        BIGSERIAL PRIMARY KEY,
    user_name VARCHAR(128) NOT NULL,
    action    VARCHAR(64)  NOT NULL,
    entity    VARCHAR(64)  NOT NULL,
    entity_id BIGINT,
    at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    detail    TEXT
);

CREATE INDEX idx_customer_name_trgm ON customer USING GIN (name gin_trgm_ops);
CREATE INDEX idx_payment_payer_trgm ON payment USING GIN (payer gin_trgm_ops);
CREATE INDEX idx_invoice_number_trgm ON invoice USING GIN (number gin_trgm_ops);
CREATE INDEX idx_payment_narration_fts ON payment USING GIN (to_tsvector('simple', coalesce(narration, '')));
