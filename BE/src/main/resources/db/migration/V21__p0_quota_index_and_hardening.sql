-- Optimizes AiTokenQuotaService.reconcileExpired() which queries
-- WHERE status = 'PENDING' AND expires_at <= ? ORDER BY created_at LIMIT 100
CREATE INDEX idx_ai_token_ops_status_expires ON ai_token_operations (status, expires_at, created_at);
