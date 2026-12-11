-- Customer Data Hub, Interaction Timeline & External/Embed Ingestion Keys.
-- Uses ${text_type} and TIMESTAMP(6) for seamless MySQL 8 and H2 compatibility.

CREATE TABLE customers (
    id VARCHAR(36) NOT NULL,
    owner_id VARCHAR(36) NOT NULL,
    external_id VARCHAR(128),
    full_name VARCHAR(160),
    email VARCHAR(190),
    phone VARCHAR(64),
    company VARCHAR(160),
    country VARCHAR(120),
    lead_status VARCHAR(32) NOT NULL DEFAULT 'NEW',
    source_channel VARCHAR(40) NOT NULL,
    source_bot_id VARCHAR(36),
    source_session_id VARCHAR(64),
    source_url VARCHAR(512),
    interests_summary ${text_type},
    tags_json ${text_type},
    custom_attributes_json ${text_type},
    notes ${text_type},
    message_count INT NOT NULL DEFAULT 0,
    last_message_preview VARCHAR(500),
    last_interaction_at TIMESTAMP(6),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_customers PRIMARY KEY (id)
);

CREATE INDEX idx_customers_owner_email ON customers (owner_id, email);
CREATE INDEX idx_customers_owner_phone ON customers (owner_id, phone);
CREATE INDEX idx_customers_owner_external_id ON customers (owner_id, external_id);
CREATE INDEX idx_customers_owner_source_session ON customers (owner_id, source_session_id);
CREATE INDEX idx_customers_owner_updated ON customers (owner_id, updated_at);

CREATE TABLE customer_interactions (
    id VARCHAR(36) NOT NULL,
    customer_id VARCHAR(36) NOT NULL,
    channel VARCHAR(40) NOT NULL,
    session_id VARCHAR(64),
    role VARCHAR(24) NOT NULL,
    content ${text_type} NOT NULL,
    extracted_fields_json ${text_type},
    created_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_customer_interactions PRIMARY KEY (id),
    CONSTRAINT fk_customer_interactions_customer FOREIGN KEY (customer_id) REFERENCES customers (id) ON DELETE CASCADE
);

CREATE INDEX idx_customer_interactions_customer_created ON customer_interactions (customer_id, created_at);

CREATE TABLE customer_ingestion_keys (
    id VARCHAR(36) NOT NULL,
    owner_id VARCHAR(36) NOT NULL,
    name VARCHAR(120) NOT NULL,
    key_prefix VARCHAR(24) NOT NULL,
    key_hash VARCHAR(64) NOT NULL,
    embed_public_key VARCHAR(48) NOT NULL,
    allowed_origins VARCHAR(1000),
    allow_embed_read BOOLEAN NOT NULL DEFAULT FALSE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    last_used_at TIMESTAMP(6),
    created_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_customer_ingestion_keys PRIMARY KEY (id),
    CONSTRAINT uk_customer_ingestion_keys_hash UNIQUE (key_hash),
    CONSTRAINT uk_customer_ingestion_keys_embed UNIQUE (embed_public_key)
);

CREATE INDEX idx_customer_ingestion_keys_owner ON customer_ingestion_keys (owner_id, created_at);
