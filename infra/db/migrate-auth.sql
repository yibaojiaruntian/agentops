-- 已有库升级：组织与认证（幂等，适用于 MySQL 8）
USE agentops;

CREATE TABLE IF NOT EXISTS organization (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  name          VARCHAR(128) NOT NULL,
  slug          VARCHAR(128) NOT NULL,
  owner_user_id BIGINT,
  created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_org_slug (slug)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS org_member (
  id         BIGINT      NOT NULL AUTO_INCREMENT,
  org_id     BIGINT      NOT NULL,
  user_id    BIGINT      NOT NULL,
  role       VARCHAR(16) NOT NULL DEFAULT 'viewer',
  created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_org_member (org_id, user_id),
  KEY idx_org_member_user (user_id),
  CONSTRAINT fk_org_member_org FOREIGN KEY (org_id) REFERENCES organization (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS auth_session (
  id             BIGINT      NOT NULL AUTO_INCREMENT,
  user_id        BIGINT      NOT NULL,
  current_org_id BIGINT,
  token_hash     CHAR(64)    NOT NULL,
  created_at     DATETIME    NOT NULL,
  last_seen_at   DATETIME    NOT NULL,
  expires_at     DATETIME    NOT NULL,
  revoked_at     DATETIME,
  PRIMARY KEY (id),
  UNIQUE KEY uk_auth_session_token (token_hash),
  KEY idx_auth_session_user (user_id),
  CONSTRAINT fk_auth_session_user FOREIGN KEY (user_id) REFERENCES user (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- user.enabled
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='user' AND COLUMN_NAME='enabled');
SET @s := IF(@c=0, 'ALTER TABLE user ADD COLUMN enabled TINYINT NOT NULL DEFAULT 1', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- org_id columns
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='incident' AND COLUMN_NAME='org_id');
SET @s := IF(@c=0, 'ALTER TABLE incident ADD COLUMN org_id BIGINT NOT NULL DEFAULT 1, ADD KEY idx_incident_org (org_id)', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='connector' AND COLUMN_NAME='org_id');
SET @s := IF(@c=0, 'ALTER TABLE connector ADD COLUMN org_id BIGINT NOT NULL DEFAULT 1 AFTER id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='connector' AND INDEX_NAME='uk_connector_name');
SET @s := IF(@c>0, 'ALTER TABLE connector DROP INDEX uk_connector_name, ADD UNIQUE KEY uk_connector_org_name (org_id, name)', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='topology_version' AND COLUMN_NAME='org_id');
SET @s := IF(@c=0, 'ALTER TABLE topology_version ADD COLUMN org_id BIGINT NOT NULL DEFAULT 1 AFTER id', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='topology_version' AND INDEX_NAME='uk_topology_version_no');
SET @s := IF(@c>0, 'ALTER TABLE topology_version DROP INDEX uk_topology_version_no, ADD UNIQUE KEY uk_topology_org_version_no (org_id, version_no)', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 默认组织（承接历史数据）
INSERT INTO organization (id, name, slug, owner_user_id, created_at, updated_at)
SELECT 1, '默认组织', 'default', NULL, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM organization WHERE id = 1);
