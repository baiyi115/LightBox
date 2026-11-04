-- updated_at means "last edited". With ON UPDATE CURRENT_TIMESTAMP every write
-- bumped it, so a background summary or a pin toggle reordered the list and
-- read as an edit. Content writes already set the column explicitly.
ALTER TABLE note
    MODIFY COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP;
