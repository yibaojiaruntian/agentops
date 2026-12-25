-- 告警轻量关联（事故组/父事故）幂等迁移，适用于 MySQL 8 已有库。
-- MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，这里按 information_schema 判断后再执行 ALTER。
USE agentops;

SET @has_incident_group := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'incident' AND COLUMN_NAME = 'incident_group'
);
SET @sql := IF(@has_incident_group = 0,
  'ALTER TABLE incident ADD COLUMN incident_group VARCHAR(64) NULL',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_parent_incident := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'incident' AND COLUMN_NAME = 'parent_incident_id'
);
SET @sql := IF(@has_parent_incident = 0,
  'ALTER TABLE incident ADD COLUMN parent_incident_id BIGINT NULL',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_group_index := (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'incident' AND INDEX_NAME = 'idx_incident_group'
);
SET @sql := IF(@has_group_index = 0,
  'ALTER TABLE incident ADD INDEX idx_incident_group (incident_group)',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
