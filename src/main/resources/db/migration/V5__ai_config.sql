CREATE TABLE IF NOT EXISTS `ai_config` (
  `id` BIGINT NOT NULL,
  `base_url` VARCHAR(255) NOT NULL DEFAULT '',
  `api_key` VARCHAR(255) NOT NULL DEFAULT '',
  `model` VARCHAR(64) NOT NULL DEFAULT '',
  `enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `daily_free_quota` INT NOT NULL DEFAULT 50,
  `updated_by` BIGINT DEFAULT NULL,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `ai_config` (`id`, `base_url`, `api_key`, `model`, `enabled`, `daily_free_quota`)
SELECT 1, '', '', '', 1, 50
WHERE NOT EXISTS (SELECT 1 FROM `ai_config` WHERE `id` = 1);
