ALTER TABLE `personal_agent_verification`
  DROP INDEX `uk_personal_verification_trace`,
  ADD UNIQUE KEY `uk_personal_verification_trace_global` (`evidence_trace_id`);
