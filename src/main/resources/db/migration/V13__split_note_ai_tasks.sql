-- Summary freshness switches from MD5(title \0 content) to the SHA-256 content
-- fingerprint the outbox already uses. Only summaries that were current under
-- the old hash are rewritten, so stale ones stay stale.
UPDATE note
SET summary_fingerprint = SHA2(CONCAT(COALESCE(title, ''), CHAR(1 USING utf8mb4), COALESCE(content_plain, '')), 256)
WHERE summary_fingerprint IS NOT NULL
  AND summary_fingerprint = MD5(CONCAT(COALESCE(title, ''), CHAR(0 USING utf8mb4), COALESCE(content_plain, '')));

-- AI_PIPELINE ran summary, tags, keywords and the vector index in one task.
-- Waiting rows still owe a vector index: queue it separately (the null
-- fingerprint means "current embedding model"), unless one is already waiting.
INSERT INTO async_task (task_type, aggregate_type, aggregate_id, user_id, payload_json, status,
                        fingerprint, attempts, max_attempts, next_run_at, created_at, updated_at)
SELECT 'VECTOR_INDEX', p.aggregate_type, p.aggregate_id, p.user_id, JSON_OBJECT(), 'PENDING',
       NULL, 0, p.max_attempts, NOW(3), NOW(3), NOW(3)
FROM async_task p
WHERE p.task_type = 'AI_PIPELINE'
  AND p.status IN ('PENDING', 'RETRY_WAIT', 'RUNNING')
  AND NOT EXISTS (SELECT 1 FROM async_task v
                  WHERE v.task_type = 'VECTOR_INDEX'
                    AND v.aggregate_type = p.aggregate_type
                    AND v.aggregate_id = p.aggregate_id
                    AND v.status IN ('PENDING', 'RETRY_WAIT'));

-- The summary is the user-visible part of the old pipeline; history and
-- waiting rows keep their fingerprint, which is the same SHA-256 content hash.
UPDATE async_task SET task_type = 'AI_SUMMARY' WHERE task_type = 'AI_PIPELINE';
