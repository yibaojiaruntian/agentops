-- 外部候选拓扑（幂等迁移，适用于 MySQL 8 已有库）
USE agentops;

CREATE TABLE IF NOT EXISTS topology_candidate (
  id                 BIGINT       NOT NULL AUTO_INCREMENT,
  org_id             BIGINT       NOT NULL DEFAULT 1,
  source             VARCHAR(64)  NOT NULL,
  note               VARCHAR(255),
  payload            TEXT         NOT NULL,
  status             VARCHAR(16)  NOT NULL DEFAULT 'pending',
  applied_version_id BIGINT       NULL,
  created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_topology_candidate_org (org_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
