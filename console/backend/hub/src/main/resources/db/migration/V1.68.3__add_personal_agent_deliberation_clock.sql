ALTER TABLE `personal_agent_deliberation`
  ADD COLUMN `started_at_ms` bigint NOT NULL DEFAULT 0 COMMENT 'Server epoch millis used to bind request-local expert results'
  AFTER `gate_reason`;
