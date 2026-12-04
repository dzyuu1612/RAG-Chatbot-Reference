-- PDPA / Nghi dinh 13 / GDPR customer consent, retention expiry, and PII access/erasure audit logs.
-- Compatible with both MySQL 8.4 and H2 MODE=MySQL.

ALTER TABLE customers ADD COLUMN consent_given BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE customers ADD COLUMN consent_at TIMESTAMP(6) NULL;
ALTER TABLE customers ADD COLUMN consent_source VARCHAR(64) NULL;
ALTER TABLE customers ADD COLUMN retention_expires_at TIMESTAMP(6) NULL;

CREATE INDEX idx_customers_retention_expires ON customers (retention_expires_at);

CREATE TABLE customer_pii_audit_logs (
    id VARCHAR(36) NOT NULL,
    owner_id VARCHAR(36) NOT NULL,
    actor_user_id VARCHAR(36) NULL,
    customer_id VARCHAR(36) NULL,
    action VARCHAR(48) NOT NULL,
    channel VARCHAR(48) NOT NULL,
    ip_address VARCHAR(64) NULL,
    detail VARCHAR(512) NULL,
    created_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_customer_pii_audit_logs PRIMARY KEY (id)
);

CREATE INDEX idx_customer_pii_audit_owner_created ON customer_pii_audit_logs (owner_id, created_at);
CREATE INDEX idx_customer_pii_audit_customer_created ON customer_pii_audit_logs (owner_id, customer_id, created_at);
