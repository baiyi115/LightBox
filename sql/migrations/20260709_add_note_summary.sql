ALTER TABLE `note`
  ADD COLUMN `summary` TEXT DEFAULT NULL AFTER `content_plain`;
