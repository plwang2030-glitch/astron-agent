ALTER TABLE `personal_agent_candidate`
  ADD COLUMN `source_role` varchar(16) NOT NULL DEFAULT 'GENERAL' COMMENT 'SOLVER or CRITIC phase assigned by runtime'
  AFTER `model_key`;
