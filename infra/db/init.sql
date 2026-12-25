-- AgentOps M1 数据库初始化脚本
-- 用法（本机 PowerShell）：
--   $env:MYSQL_PWD = '<你的 MySQL root 密码>'
--   & 'D:/MySQL/MySQL Server 8.0/bin/mysql.exe' -h 127.0.0.1 -P 3306 -u root < infra/db/init.sql
--
-- 幂等：CREATE DATABASE / CREATE TABLE 均使用 IF NOT EXISTS，可重复执行。

CREATE DATABASE IF NOT EXISTS agentops DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

USE agentops;

-- 6.1 用户
CREATE TABLE IF NOT EXISTS user (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  username      VARCHAR(64)  NOT NULL,
  password_hash VARCHAR(255) NOT NULL,
  display_name  VARCHAR(64),
  email         VARCHAR(128),
  enabled       TINYINT      NOT NULL DEFAULT 1,
  created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6.2 事故
CREATE TABLE IF NOT EXISTS incident (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  title         VARCHAR(255) NOT NULL,
  severity      VARCHAR(16)  NOT NULL,
  urgency       VARCHAR(16),
  priority      VARCHAR(16),
  service_name  VARCHAR(128) NOT NULL,
  org_id        BIGINT       NOT NULL DEFAULT 1,
  status        VARCHAR(32)  NOT NULL DEFAULT 'NEW',
  source        VARCHAR(32)  NOT NULL DEFAULT 'manual',
  fingerprint   VARCHAR(255) NOT NULL,
  incident_group VARCHAR(64),
  parent_incident_id BIGINT,
  summary       TEXT,
  root_cause    TEXT,
  next_steps    TEXT,
  runbook_link  VARCHAR(255),
  started_at    DATETIME     NOT NULL,
  resolved_at   DATETIME,
  review_status VARCHAR(32)  NOT NULL DEFAULT 'pending',
  review_note   TEXT,
  reviewer      VARCHAR(64),
  reviewed_at   DATETIME,
  created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_incident_fingerprint (fingerprint),
  KEY idx_incident_service (service_name),
  KEY idx_incident_status (status),
  KEY idx_incident_started (started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6.3 原始告警
CREATE TABLE IF NOT EXISTS alert (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  incident_id  BIGINT       NOT NULL,
  source       VARCHAR(32)  NOT NULL,
  alert_name   VARCHAR(255) NOT NULL,
  raw_payload  TEXT,
  status       VARCHAR(16)  NOT NULL DEFAULT 'firing',
  received_at  DATETIME     NOT NULL,
  resolved_at  DATETIME,
  fingerprint  VARCHAR(255) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_alert_incident (incident_id),
  KEY idx_alert_fingerprint (fingerprint),
  CONSTRAINT fk_alert_incident FOREIGN KEY (incident_id) REFERENCES incident (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6.8 诊断任务
CREATE TABLE IF NOT EXISTS diagnosis_task (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  incident_id  BIGINT       NOT NULL,
  method       VARCHAR(16)  NOT NULL,
  status       VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
  external_ref VARCHAR(128),
  error        TEXT,
  created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_task_incident (incident_id),
  KEY idx_task_status (status),
  CONSTRAINT fk_task_incident FOREIGN KEY (incident_id) REFERENCES incident (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6.4 连接器（内置清单由代码定义，启动时 upsert 同步）
CREATE TABLE IF NOT EXISTS connector (
  id         BIGINT       NOT NULL AUTO_INCREMENT,
  name       VARCHAR(128) NOT NULL,
  category   VARCHAR(32)  NOT NULL,
  provider   VARCHAR(64)  NOT NULL,
  status     VARCHAR(32)  NOT NULL DEFAULT 'disconnected',
  org_id     BIGINT       NOT NULL DEFAULT 1,
  config     TEXT,
  created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_connector_org_name (org_id, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 连接器能力路由（按组织持久化；adapter_type 为适配器类型或 auto，connector_id 非空表示绑定具体实例）
CREATE TABLE IF NOT EXISTS connector_route (
  org_id       BIGINT      NOT NULL,
  capability   VARCHAR(64) NOT NULL,
  adapter_type VARCHAR(64) NOT NULL,
  connector_id BIGINT      NULL,
  updated_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (org_id, capability)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 服务标签映射（规范服务名 → 各适配器实际标签；唯一键四列组合支持同一服务同适配器多标签）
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

-- 6.6 证据条目（supports: support 支持 / rule_out 排除）
CREATE TABLE IF NOT EXISTS evidence (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  incident_id   BIGINT       NOT NULL,
  report_id     BIGINT,
  evidence_type VARCHAR(32)  NOT NULL,
  source        VARCHAR(128) NOT NULL,
  locator       VARCHAR(512) NOT NULL,
  observation   TEXT         NOT NULL,
  supports      VARCHAR(16)  NOT NULL DEFAULT 'support',
  created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_evidence_incident (incident_id),
  KEY idx_evidence_report (report_id),
  CONSTRAINT fk_evidence_incident FOREIGN KEY (incident_id) REFERENCES incident (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6.7 诊断报告
CREATE TABLE IF NOT EXISTS diagnosis_report (
  id                  BIGINT       NOT NULL AUTO_INCREMENT,
  incident_id         BIGINT       NOT NULL,
  method              VARCHAR(16)  NOT NULL,
  verdict             VARCHAR(16)  NOT NULL,
  confidence          VARCHAR(32)  NOT NULL,
  root_cause_service  VARCHAR(128),
  fault_type          VARCHAR(32),
  evidence_json       TEXT,
  ruled_out_json      TEXT,
  not_obtained_json   TEXT,
  explanation         TEXT,
  next_steps          TEXT,
  model               VARCHAR(64),
  cost                DECIMAL(10, 6),
  duration_ms         BIGINT,
  source_note         VARCHAR(255),
  created_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_report_incident (incident_id),
  KEY idx_report_created (created_at),
  CONSTRAINT fk_report_incident FOREIGN KEY (incident_id) REFERENCES incident (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- M2.5 调查步骤（RCA 时间线的步骤来源）
CREATE TABLE IF NOT EXISTS diagnosis_step (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  incident_id    BIGINT       NOT NULL,
  report_id      BIGINT,
  task_id        BIGINT,
  round          INT          NOT NULL DEFAULT 0,
  title          VARCHAR(255) NOT NULL,
  tool           VARCHAR(128),
  summary        TEXT,
  evidence_refs  VARCHAR(512),
  origin         VARCHAR(32)  NOT NULL DEFAULT 'agent',
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_step_incident (incident_id),
  KEY idx_step_round (incident_id, round),
  CONSTRAINT fk_step_incident FOREIGN KEY (incident_id) REFERENCES incident (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- M5 通知记录（id / incident_id / channel / receiver / title / content / status / sent_at）
CREATE TABLE IF NOT EXISTS notification (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  incident_id BIGINT       NOT NULL,
  channel     VARCHAR(32)  NOT NULL,
  receiver    VARCHAR(128) NOT NULL,
  title       VARCHAR(255) NOT NULL,
  content     TEXT,
  status      VARCHAR(16)  NOT NULL,
  sent_at     DATETIME     NOT NULL,
  PRIMARY KEY (id),
  KEY idx_notification_incident (incident_id),
  KEY idx_notification_sent (sent_at),
  CONSTRAINT fk_notification_incident FOREIGN KEY (incident_id) REFERENCES incident (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- M6 受管服务拓扑（版本快照 + 节点 + 依赖边 + 部署同步状态）
CREATE TABLE IF NOT EXISTS topology_version (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  org_id         BIGINT       NOT NULL DEFAULT 1,
  version_no     INT          NOT NULL,
  effective_from DATETIME     NOT NULL,
  source         VARCHAR(32)  NOT NULL,
  note           VARCHAR(255),
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_topology_org_version_no (org_id, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS topology_node (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  version_id    BIGINT       NOT NULL,
  service_name  VARCHAR(128) NOT NULL,
  display_name  VARCHAR(128),
  kind          VARCHAR(32)  NOT NULL DEFAULT 'business',
  source        VARCHAR(32)  NOT NULL DEFAULT 'manual',
  locked        TINYINT      NOT NULL DEFAULT 0,
  active        TINYINT      NOT NULL DEFAULT 1,
  first_seen_at DATETIME,
  last_seen_at  DATETIME,
  PRIMARY KEY (id),
  UNIQUE KEY uk_topology_node (version_id, service_name),
  KEY idx_topology_node_version (version_id),
  CONSTRAINT fk_topology_node_version FOREIGN KEY (version_id) REFERENCES topology_version (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS topology_edge (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  version_id   BIGINT       NOT NULL,
  from_service VARCHAR(128) NOT NULL,
  to_service   VARCHAR(128) NOT NULL,
  source       VARCHAR(32)  NOT NULL DEFAULT 'manual',
  locked       TINYINT      NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_topology_edge (version_id, from_service, to_service),
  KEY idx_topology_edge_version (version_id),
  CONSTRAINT fk_topology_edge_version FOREIGN KEY (version_id) REFERENCES topology_version (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS topology_sync_state (
  id              INT          NOT NULL,
  last_attempt_at DATETIME,
  last_success_at DATETIME,
  last_status     VARCHAR(16),
  last_message    VARCHAR(500),
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 外部候选拓扑（pending / applied / discarded；payload 为候选节点与边的 JSON 原始快照）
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


-- 组织与认证（organization-auth）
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

-- 组织邀请（邀请码只存 SHA-256；明文只在创建时返回一次）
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