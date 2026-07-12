ALTER TABLE `user`
  ADD COLUMN `role` VARCHAR(16) NOT NULL DEFAULT 'USER' AFTER `email`,
  ADD COLUMN `account_type` VARCHAR(24) NOT NULL DEFAULT 'NORMAL' AFTER `role`,
  ADD COLUMN `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' AFTER `account_type`,
  ADD COLUMN `expires_at` DATETIME DEFAULT NULL AFTER `status`,
  ADD COLUMN `created_by` BIGINT DEFAULT NULL AFTER `expires_at`,
  ADD KEY `idx_user_role_status` (`role`, `status`),
  ADD KEY `idx_user_account_expiry` (`account_type`, `expires_at`);

ALTER TABLE `operation_log`
  ADD COLUMN `actor_user_id` BIGINT DEFAULT NULL AFTER `user_id`,
  ADD COLUMN `subject_user_id` BIGINT DEFAULT NULL AFTER `actor_user_id`,
  ADD COLUMN `demo_session_id` VARCHAR(36) DEFAULT NULL AFTER `subject_user_id`,
  ADD KEY `idx_operation_log_actor_created` (`actor_user_id`, `created_at`),
  ADD KEY `idx_operation_log_demo_session` (`demo_session_id`, `created_at`);

CREATE TABLE `site_config` (
  `id` BIGINT NOT NULL,
  `registration_enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `updated_by` BIGINT DEFAULT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `site_config` (`id`, `registration_enabled`) VALUES (1, 1);

CREATE TABLE `demo_release` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `version` INT NOT NULL,
  `snapshot_schema_version` INT NOT NULL DEFAULT 1,
  `snapshot_json` LONGTEXT NOT NULL,
  `checksum` VARCHAR(64) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `created_by` BIGINT NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `published_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_demo_release_version` (`version`),
  KEY `idx_demo_release_status_created` (`status`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `demo_config` (
  `id` BIGINT NOT NULL,
  `enabled` TINYINT(1) NOT NULL DEFAULT 0,
  `template_user_id` BIGINT DEFAULT NULL,
  `published_release_id` BIGINT DEFAULT NULL,
  `title` VARCHAR(120) NOT NULL DEFAULT 'LightBox Demo',
  `notice` VARCHAR(255) NOT NULL DEFAULT '演示数据将在会话结束后清理',
  `default_note_key` VARCHAR(64) DEFAULT NULL,
  `suggested_prompts_json` JSON DEFAULT NULL,
  `capabilities_json` JSON DEFAULT NULL,
  `session_ttl_minutes` INT NOT NULL DEFAULT 120,
  `max_active_sessions` INT NOT NULL DEFAULT 20,
  `session_ai_quota` INT NOT NULL DEFAULT 20,
  `daily_ai_quota` INT NOT NULL DEFAULT 200,
  `updated_by` BIGINT DEFAULT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `demo_config` (
  `id`, `enabled`, `suggested_prompts_json`, `capabilities_json`
) VALUES (
  1,
  0,
  JSON_ARRAY('总结当前笔记', '查找相关笔记', '创建一篇部署检查清单'),
  JSON_OBJECT(
    'NOTE_EDIT', true,
    'NOTE_DELETE', true,
    'FOLDER_MANAGE', true,
    'TAG_MANAGE', true,
    'SHARE', true,
    'IMAGE_UPLOAD', true,
    'AGENT', true,
    'AGENT_WRITE', true
  )
);

CREATE TABLE `demo_session` (
  `id` VARCHAR(36) NOT NULL,
  `release_id` BIGINT DEFAULT NULL,
  `user_id` BIGINT NOT NULL,
  `type` VARCHAR(16) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `capabilities_json` JSON DEFAULT NULL,
  `ai_quota` INT NOT NULL DEFAULT 0,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `last_seen_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `expires_at` DATETIME NOT NULL,
  `ip_hash` VARCHAR(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_demo_session_user` (`user_id`),
  KEY `idx_demo_session_status_expiry` (`status`, `expires_at`),
  KEY `idx_demo_session_release` (`release_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
