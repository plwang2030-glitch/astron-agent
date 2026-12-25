ALTER TABLE `personal_agent_candidate`
  ADD COLUMN `source_task` varchar(2000) DEFAULT NULL COMMENT 'Actual delegated task used to establish critic target provenance'
  AFTER `source_role`;

ALTER TABLE `personal_agent_verification`
  ADD COLUMN `target_candidate_id` bigint DEFAULT NULL COMMENT 'Solver candidate explicitly challenged by a critic'
  AFTER `candidate_id`;
