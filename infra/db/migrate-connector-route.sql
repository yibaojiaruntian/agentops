-- 连接器路由按组织持久化（幂等迁移，适用于已有库）
CREATE TABLE IF NOT EXISTS connector_route (
  org_id       BIGINT      NOT NULL,
  capability   VARCHAR(64) NOT NULL,
  adapter_type VARCHAR(64) NOT NULL,
  updated_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (org_id, capability)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
