-- Folders become pages. A folder was already a container the user named and
-- nested, which is exactly what a parent note is in a nested-page workspace, so
-- the two trees collapse into the note tree that note.parent_id already models.
--
-- 1. Materialise every folder as an empty note owned by the same user.
ALTER TABLE `note` ADD COLUMN `legacy_folder_id` BIGINT DEFAULT NULL AFTER `parent_id`;

INSERT INTO `note`
  (`user_id`, `title`, `content_md`, `content_plain`, `parent_id`, `sort_order`,
   `is_pinned`, `version`, `created_at`, `updated_at`, `legacy_folder_id`)
SELECT f.`user_id`, f.`name`, '', '', NULL, f.`sort_order`,
       0, 1, NOW(), NOW(), f.`id`
FROM `folder` f
ORDER BY f.`id`;

-- 2. A top-level note that lived in a folder now lives under that folder's
--    page. A note that already had a note parent keeps it: that parent places
--    it in the same subtree, and overwriting it would flatten nested notes.
UPDATE `note` n
JOIN `note` page ON page.`legacy_folder_id` = n.`folder_id`
SET n.`parent_id` = page.`id`
WHERE n.`folder_id` IS NOT NULL AND n.`legacy_folder_id` IS NULL AND n.`parent_id` IS NULL;

-- 3. A folder nested in another folder becomes a child page of it.
UPDATE `note` page
JOIN `folder` f ON page.`legacy_folder_id` = f.`id`
LEFT JOIN `note` parent_page ON parent_page.`legacy_folder_id` = f.`parent_id`
SET page.`parent_id` = parent_page.`id`;

-- 4. Drop the folder model: columns, their indexes and the foreign keys.
ALTER TABLE `note` DROP FOREIGN KEY `fk_note_folder`;
ALTER TABLE `note`
  DROP INDEX `idx_note_folder`,
  DROP INDEX `idx_note_user_folder`,
  DROP INDEX `idx_note_user_folder_pinned_updated`,
  DROP INDEX `idx_note_user_folder_deleted_pinned_updated`,
  DROP COLUMN `folder_id`,
  DROP COLUMN `legacy_folder_id`;

ALTER TABLE `note_revision` DROP FOREIGN KEY `fk_note_revision_folder`;
ALTER TABLE `note_revision`
  DROP INDEX `idx_note_revision_folder`,
  DROP COLUMN `folder_id`;

DROP TABLE `folder`;
