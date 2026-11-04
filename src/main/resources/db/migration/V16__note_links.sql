-- Internal links are resolved from page content on save. Numeric path links
-- that already existed are backfilled here, so backlinks work without waiting
-- for every page to be edited once.
CREATE TABLE `note_link` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL,
  `source_id` BIGINT NOT NULL,
  `target_id` BIGINT NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_note_link_source_target` (`source_id`, `target_id`),
  KEY `idx_note_link_target` (`user_id`, `target_id`),
  KEY `idx_note_link_source` (`user_id`, `source_id`),
  CONSTRAINT `fk_note_link_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_note_link_source` FOREIGN KEY (`source_id`) REFERENCES `note` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_note_link_target` FOREIGN KEY (`target_id`) REFERENCES `note` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO `note_link` (`user_id`, `source_id`, `target_id`, `created_at`)
WITH RECURSIVE `link_positions` AS (
  SELECT `id` AS `source_id`, `user_id`, `content_md`,
         LOCATE('/notes/', `content_md`) AS `pos`, 1 AS `n`
  FROM `note`
  WHERE `deleted_at` IS NULL AND `content_md` LIKE '%/notes/%'
  UNION ALL
  SELECT `source_id`, `user_id`, `content_md`,
         LOCATE('/notes/', `content_md`, `pos` + 7), `n` + 1
  FROM `link_positions`
  WHERE `pos` > 0 AND `n` < 100
)
SELECT lp.`user_id`, lp.`source_id`, t.`id`, NOW()
FROM `link_positions` lp
JOIN `note` t
  ON t.`id` = CAST(REGEXP_SUBSTR(SUBSTRING(lp.`content_md`, lp.`pos` + 7), '^[0-9]+') AS UNSIGNED)
 AND t.`user_id` = lp.`user_id`
 AND t.`deleted_at` IS NULL
WHERE lp.`pos` > 0 AND t.`id` <> lp.`source_id`;
