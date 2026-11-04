-- Page appearance is workspace data, not a browser preference: the icon and
-- cover follow the page across devices, shares and demo snapshots.
ALTER TABLE `note`
  ADD COLUMN `icon` VARCHAR(16) NULL AFTER `title`,
  ADD COLUMN `cover` VARCHAR(255) NULL AFTER `icon`;
