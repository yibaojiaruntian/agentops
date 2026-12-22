-- 服务标签映射（幂等迁移，适用于 MySQL 8 已有库）
USE agentops;

CREATE TABLE IF NOT EXISTS service_label_mapping (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  org_id       BIGINT       NOT NULL DEFAULT 1,
  service_name VARCHAR(128) NOT NULL,
  adapter_type VARCHAR(64)  NOT NULL,
  label_key    VARCHAR(64)  NOT NULL,
  label_value  VARCHAR(256) NOT NULL,
  updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_service_label_mapping (org_id, service_name, adapter_type, label_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
