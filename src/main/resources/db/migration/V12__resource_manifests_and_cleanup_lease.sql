ALTER TABLE demo_session ADD COLUMN cleaning_until DATETIME(3) NULL;
UPDATE demo_session SET cleaning_until=NOW(3) WHERE status='CLEANING';
CREATE TABLE resource_manifest (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 user_id BIGINT NOT NULL, keys_json JSON NOT NULL, kind VARCHAR(16) NOT NULL,
 status VARCHAR(16) NOT NULL, created_at DATETIME(3) NOT NULL,
 KEY idx_manifest_staging (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
