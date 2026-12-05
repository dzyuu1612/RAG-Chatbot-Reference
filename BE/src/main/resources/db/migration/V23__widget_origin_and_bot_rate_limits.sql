-- Per-bot widget allowed origins and optional per-bot RPM/RPD rate-limit overrides.
-- Compatible with both MySQL 8.4 and H2 MODE=MySQL.

ALTER TABLE studio_bots ADD COLUMN allowed_origins VARCHAR(2000) NULL;
ALTER TABLE studio_bots ADD COLUMN widget_rpm INT NULL;
ALTER TABLE studio_bots ADD COLUMN widget_rpd INT NULL;
