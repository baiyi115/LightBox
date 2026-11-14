-- Keep committed sequence allocation monotonic even after event retention deletes rows.
ALTER TABLE agent_run ADD COLUMN last_event_seq BIGINT NOT NULL DEFAULT 0 AFTER events_complete;
UPDATE agent_run r
JOIN (SELECT run_id, MAX(seq) AS max_seq FROM agent_run_event GROUP BY run_id) e ON e.run_id = r.id
SET r.last_event_seq = e.max_seq;
