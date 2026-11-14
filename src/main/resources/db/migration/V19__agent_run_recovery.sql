-- Existing histories may have gaps from best-effort inserts; only new runs opt in.
ALTER TABLE agent_run
    ADD COLUMN assistant_message_id BIGINT DEFAULT NULL AFTER current_note_id,
    ADD COLUMN events_complete BOOLEAN NOT NULL DEFAULT FALSE AFTER assistant_message_id;
