-- 测试用 H2 表结构（与 infra/db/init.sql 的 MySQL 结构对齐，MODE=MySQL）
CREATE TABLE IF NOT EXISTS incident (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  title         VARCHAR(255) NOT NULL,
  severity      VARCHAR(16)  NOT NULL,
  urgency       VARCHAR(16),
  priority      VARCHAR(16),
  service_name  VARCHAR(128) NOT NULL,
  status        VARCHAR(32)  NOT NULL DEFAULT 'NEW',
  source        VARCHAR(32)  NOT NULL DEFAULT 'manual',
  fingerprint   VARCHAR(255) NOT NULL,
  summary       CLOB,
  root_cause    CLOB,
  next_steps    CLOB,
  runbook_link  VARCHAR(255),
  started_at    TIMESTAMP    NOT NULL,
  resolved_at   TIMESTAMP,
  review_status VARCHAR(32)  NOT NULL DEFAULT 'pending',
  review_note   CLOB,
  reviewer      VARCHAR(64),
  reviewed_at   TIMESTAMP,
  created_at    TIMESTAMP    NOT NULL,
  updated_at    TIMESTAMP    NOT NULL
);

CREATE TABLE IF NOT EXISTS alert (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  incident_id  BIGINT       NOT NULL,
  source       VARCHAR(32)  NOT NULL,
  alert_name   VARCHAR(255) NOT NULL,
  raw_payload  CLOB,
  status       VARCHAR(16)  NOT NULL DEFAULT 'firing',
  received_at  TIMESTAMP    NOT NULL,
  resolved_at  TIMESTAMP,
  fingerprint  VARCHAR(255) NOT NULL
);

CREATE TABLE IF NOT EXISTS diagnosis_task (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  incident_id  BIGINT       NOT NULL,
  method       VARCHAR(16)  NOT NULL,
  status       VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
  external_ref VARCHAR(128),
  error        CLOB,
  created_at   TIMESTAMP    NOT NULL,
  updated_at   TIMESTAMP    NOT NULL
);

CREATE TABLE IF NOT EXISTS user (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  username      VARCHAR(64)  NOT NULL,
  password_hash VARCHAR(255) NOT NULL,
  display_name  VARCHAR(64),
  email         VARCHAR(128),
  created_at    TIMESTAMP    NOT NULL
);

CREATE TABLE IF NOT EXISTS connector (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  name       VARCHAR(128) NOT NULL,
  category   VARCHAR(32)  NOT NULL,
  provider   VARCHAR(64)  NOT NULL,
  status     VARCHAR(32)  NOT NULL DEFAULT 'disconnected',
  config     CLOB,
  created_at TIMESTAMP    NOT NULL,
  updated_at TIMESTAMP    NOT NULL,
  CONSTRAINT uk_connector_name UNIQUE (name)
);
