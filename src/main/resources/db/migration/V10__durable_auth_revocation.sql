CREATE TABLE auth_revocation (
  revocation_key VARCHAR(160) NOT NULL PRIMARY KEY,
  boundary_ms BIGINT NOT NULL,
  expires_at DATETIME(3) NOT NULL,
  KEY idx_auth_revocation_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
