-- Payment identification mappings: the MICR line read from a check and the payer alias a reviewer confirms
-- when linking a payment by hand. A later payment with the same MICR key or payer alias is identified as the
-- mapped customer and matched to that customer's open invoices automatically.
ALTER TABLE payment ADD COLUMN micr VARCHAR(100);

CREATE TABLE customer_alias (
    id          BIGSERIAL PRIMARY KEY,
    customer_id BIGINT NOT NULL REFERENCES customer(id) ON DELETE CASCADE,
    alias       VARCHAR(255) NOT NULL,
    alias_key   VARCHAR(255) NOT NULL UNIQUE,
    created_by  VARCHAR(128),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX idx_customer_alias_customer ON customer_alias (customer_id);

CREATE TABLE micr_mapping (
    id          BIGSERIAL PRIMARY KEY,
    customer_id BIGINT NOT NULL REFERENCES customer(id) ON DELETE CASCADE,
    micr_key    VARCHAR(128) NOT NULL UNIQUE,
    micr        VARCHAR(100) NOT NULL,
    created_by  VARCHAR(128),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX idx_micr_mapping_customer ON micr_mapping (customer_id);
