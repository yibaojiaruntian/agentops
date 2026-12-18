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
  status        VARCHAR(32)  NOT NULL DEFAULT 'NEW',
  source        VARCHAR(32)  NOT NULL DEFAULT 'manual',
  fingerprint   VARCHAR(255) NOT NULL,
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
  config     TEXT,
  created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_connector_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
