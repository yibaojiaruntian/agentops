-- 已有库升级：组织邀请（幂等，适用于 MySQL 8）
USE agentops;

CREATE TABLE IF NOT EXISTS org_invite (
  id         BIGINT      NOT NULL AUTO_INCREMENT,
  org_id     BIGINT      NOT NULL,
  code_hash  CHAR(64)    NOT NULL,
  role       VARCHAR(16) NOT NULL DEFAULT 'viewer',
  created_by BIGINT      NOT NULL,
  expires_at DATETIME    NOT NULL,
  max_uses   INT         NOT NULL DEFAULT 0,
  used_count INT         NOT NULL DEFAULT 0,
  revoked_at DATETIME,
  created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_org_invite_code (code_hash),
  KEY idx_org_invite_org (org_id),
  CONSTRAINT fk_org_invite_org FOREIGN KEY (org_id) REFERENCES organization (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
