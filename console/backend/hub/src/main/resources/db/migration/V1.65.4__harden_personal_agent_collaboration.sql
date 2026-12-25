ALTER TABLE `personal_agent_verification`
  ADD COLUMN `evidence_trace_id` varchar(64) DEFAULT NULL COMMENT 'One-time request-local tool trace bound to this verification'
  AFTER `source`,
  ADD UNIQUE KEY `uk_personal_verification_trace` (`deliberation_id`, `evidence_trace_id`);

ALTER TABLE `personal_agent_deliberation`
  ADD COLUMN `approved_by_uid` varchar(128) DEFAULT NULL AFTER `decision_id`,
  ADD COLUMN `approval_comment` varchar(1000) DEFAULT NULL AFTER `approved_by_uid`,
  ADD COLUMN `approved_at` datetime DEFAULT NULL AFTER `approval_comment`;
