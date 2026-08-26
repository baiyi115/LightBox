CREATE TABLE IF NOT EXISTS `agent_run` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `conversation_id` BIGINT NOT NULL,
  `user_id` BIGINT NOT NULL,
  `status` VARCHAR(24) NOT NULL,
  `trigger_type` VARCHAR(24) NOT NULL DEFAULT 'CHAT',
  `input_query` TEXT,
  `current_note_id` BIGINT DEFAULT NULL,
  `error_message` VARCHAR(1024) DEFAULT NULL,
  `started_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `finished_at` DATETIME(3) DEFAULT NULL,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_agent_run_conversation` (`conversation_id`, `id`),
  KEY `idx_agent_run_user_status` (`user_id`, `status`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `agent_run_event` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `run_id` BIGINT NOT NULL,
  `seq` BIGINT NOT NULL,
  `event_type` VARCHAR(32) NOT NULL,
  `payload_json` JSON DEFAULT NULL,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_run_event_seq` (`run_id`, `seq`),
  KEY `idx_agent_run_event_run` (`run_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `agent_pending_action` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `action_id` VARCHAR(64) NOT NULL,
  `user_id` BIGINT NOT NULL,
  `conversation_id` BIGINT NOT NULL,
  `run_id` BIGINT DEFAULT NULL,
  `assistant_message_id` BIGINT DEFAULT NULL,
  `tool_call_id` VARCHAR(64) DEFAULT NULL,
  `action_type` VARCHAR(32) NOT NULL,
  `payload_json` JSON NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  `expires_at` DATETIME(3) NOT NULL,
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_pending_action_id` (`action_id`),
  KEY `idx_agent_pending_action_user_status` (`user_id`, `status`, `expires_at`),
  KEY `idx_agent_pending_action_conversation` (`conversation_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE `agent_conversation`
  ADD COLUMN `active_run_id` BIGINT DEFAULT NULL AFTER `status`,
  ADD KEY `idx_agent_conversation_active_run` (`active_run_id`);
