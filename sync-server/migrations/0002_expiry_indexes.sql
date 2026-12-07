CREATE INDEX IF NOT EXISTS idx_sessions_expires ON sessions(expires_at_ms);
CREATE INDEX IF NOT EXISTS idx_email_otps_expires ON email_otps(expires_at_ms);
CREATE INDEX IF NOT EXISTS idx_oauth_states_expires ON oauth_states(expires_at_ms);
CREATE INDEX IF NOT EXISTS idx_oauth_exchanges_expires ON oauth_exchanges(expires_at_ms);
CREATE INDEX IF NOT EXISTS idx_rate_limits_window ON rate_limits(window_start_ms);
