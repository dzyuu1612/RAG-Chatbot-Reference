-- HubCore connector & data governance configuration per Studio bot.
-- Uses CHAR(36) to match studio_bots.id in both MySQL 8 InnoDB and H2 test mode.

CREATE TABLE bot_hubcore_configs (
    bot_id CHAR(36) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    hubcore_url VARCHAR(512),
    encrypted_api_key ${long_text_type},
    api_key_hint VARCHAR(32),
    auth_header_name VARCHAR(64) NOT NULL DEFAULT 'X-Api-Key',
    endpoint_path VARCHAR(255) NOT NULL DEFAULT '/api/v1/context',
    allowed_scopes_json ${long_text_type},
    allowed_fields_json ${long_text_type},
    blocked_fields_json ${long_text_type},
    max_records INT NOT NULL DEFAULT 20,
    timeout_ms INT NOT NULL DEFAULT 5000,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT pk_bot_hubcore_configs PRIMARY KEY (bot_id),
    CONSTRAINT fk_bot_hubcore_config_bot FOREIGN KEY (bot_id) REFERENCES studio_bots (id) ON DELETE CASCADE
);
