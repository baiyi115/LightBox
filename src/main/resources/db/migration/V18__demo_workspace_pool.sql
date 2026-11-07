-- Demo workspaces are cloned ahead of a visitor and handed out with one claim.
-- baseline_json maps each template page key to the note id it was cloned into,
-- so a recycled workspace can be restored by difference instead of a re-clone.
ALTER TABLE demo_session
    ADD COLUMN baseline_json MEDIUMTEXT NULL,
    ADD COLUMN default_note_id BIGINT DEFAULT NULL,
    ADD COLUMN prepared_at DATETIME(3) NULL,
    ADD KEY idx_demo_session_pool (status, release_id, expires_at);
