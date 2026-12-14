CREATE INDEX idx_studio_session_expires_at ON studio_bot_sessions (expires_at);

ALTER TABLE studio_bots ADD COLUMN allowed_origins VARCHAR(2000) NULL;
ALTER TABLE studio_bots ADD COLUMN widget_rpm INT NULL;
ALTER TABLE studio_bots ADD COLUMN widget_rpd INT NULL;
