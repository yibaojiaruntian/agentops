-- 测试用 H2 表结构（与 infra/db/init.sql 的 MySQL 结构对齐，MODE=MySQL）
CREATE TABLE IF NOT EXISTS incident (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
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
  enabled       TINYINT      NOT NULL DEFAULT 1,
  created_at    TIMESTAMP    NOT NULL
);

CREATE TABLE IF NOT EXISTS connector (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  name         VARCHAR(128) NOT NULL,
  category     VARCHAR(32)  NOT NULL,
  provider     VARCHAR(64)  NOT NULL,
  adapter_type VARCHAR(64)  NOT NULL DEFAULT '',
  environment  VARCHAR(32)  NOT NULL DEFAULT 'default',
  status       VARCHAR(32)  NOT NULL DEFAULT 'disconnected',
  org_id       BIGINT       NOT NULL DEFAULT 1,
  config       CLOB,
  created_at   TIMESTAMP    NOT NULL,
  updated_at   TIMESTAMP    NOT NULL,
  CONSTRAINT uk_connector_org_name UNIQUE (org_id, name)
);

CREATE TABLE IF NOT EXISTS connector_route (
  org_id       BIGINT      NOT NULL,
  capability   VARCHAR(64) NOT NULL,
  adapter_type VARCHAR(64) NOT NULL,
  connector_id BIGINT      NULL,
  updated_at   TIMESTAMP   NOT NULL,
  PRIMARY KEY (org_id, capability)
);

CREATE TABLE IF NOT EXISTS evidence (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  incident_id   BIGINT       NOT NULL,
  report_id     BIGINT,
  evidence_type VARCHAR(32)  NOT NULL,
  source        VARCHAR(128) NOT NULL,
  locator       VARCHAR(512) NOT NULL,
  observation   CLOB         NOT NULL,
  supports      VARCHAR(16)  NOT NULL DEFAULT 'support',
  created_at    TIMESTAMP    NOT NULL
);

CREATE TABLE IF NOT EXISTS diagnosis_report (
  id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
  incident_id        BIGINT       NOT NULL,
  method             VARCHAR(16)  NOT NULL,
  verdict            VARCHAR(16)  NOT NULL,
  confidence         VARCHAR(32)  NOT NULL,
  root_cause_service VARCHAR(128),
  fault_type         VARCHAR(32),
  evidence_json      CLOB,
  ruled_out_json     CLOB,
  not_obtained_json  CLOB,
  explanation        CLOB,
  next_steps         CLOB,
  model              VARCHAR(64),
  cost               DECIMAL(10, 6),
  duration_ms        BIGINT,
  source_note        VARCHAR(255),
  created_at         TIMESTAMP    NOT NULL
);

CREATE TABLE IF NOT EXISTS diagnosis_step (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  incident_id   BIGINT       NOT NULL,
  report_id     BIGINT,
  task_id       BIGINT,
  round         INT          NOT NULL DEFAULT 0,
  title         VARCHAR(255) NOT NULL,
  tool          VARCHAR(128),
  summary       CLOB,
  evidence_refs VARCHAR(512),
  origin        VARCHAR(32)  NOT NULL DEFAULT 'agent',
  created_at    TIMESTAMP    NOT NULL
);

CREATE TABLE IF NOT EXISTS notification (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  incident_id BIGINT       NOT NULL,
  channel     VARCHAR(32)  NOT NULL,
  receiver    VARCHAR(128) NOT NULL,
  title       VARCHAR(255) NOT NULL,
  content     CLOB,
  status      VARCHAR(16)  NOT NULL,
  sent_at     TIMESTAMP    NOT NULL
);

CREATE TABLE IF NOT EXISTS topology_version (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id         BIGINT       NOT NULL DEFAULT 1,
  version_no     INT          NOT NULL,
  effective_from TIMESTAMP    NOT NULL,
  source         VARCHAR(32)  NOT NULL,
  note           VARCHAR(255),
  created_at     TIMESTAMP    NOT NULL,
  CONSTRAINT uk_topology_org_version_no UNIQUE (org_id, version_no)
);

CREATE TABLE IF NOT EXISTS topology_node (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  version_id    BIGINT       NOT NULL,
  service_name  VARCHAR(128) NOT NULL,
  display_name  VARCHAR(128),
  kind          VARCHAR(32)  NOT NULL DEFAULT 'business',
  source        VARCHAR(32)  NOT NULL DEFAULT 'manual',
  locked        TINYINT      NOT NULL DEFAULT 0,
  active        TINYINT      NOT NULL DEFAULT 1,
  first_seen_at TIMESTAMP,
  last_seen_at  TIMESTAMP,
  CONSTRAINT uk_topology_node UNIQUE (version_id, service_name),
  CONSTRAINT fk_topology_node_version FOREIGN KEY (version_id) REFERENCES topology_version (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS topology_edge (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  version_id   BIGINT       NOT NULL,
  from_service VARCHAR(128) NOT NULL,
  to_service   VARCHAR(128) NOT NULL,
  source       VARCHAR(32)  NOT NULL DEFAULT 'manual',
  locked       TINYINT      NOT NULL DEFAULT 0,
  CONSTRAINT uk_topology_edge UNIQUE (version_id, from_service, to_service),
  CONSTRAINT fk_topology_edge_version FOREIGN KEY (version_id) REFERENCES topology_version (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS topology_sync_state (
  id              INT          NOT NULL PRIMARY KEY,
  last_attempt_at TIMESTAMP,
  last_success_at TIMESTAMP,
  last_status     VARCHAR(16),
  last_message    VARCHAR(500)
);

CREATE TABLE IF NOT EXISTS service_label_mapping (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id       BIGINT       NOT NULL DEFAULT 1,
  service_name VARCHAR(128) NOT NULL,
  adapter_type VARCHAR(64)  NOT NULL,
  label_key    VARCHAR(64)  NOT NULL,
  label_value  VARCHAR(256) NOT NULL,
  updated_at   TIMESTAMP    NOT NULL,
  CONSTRAINT uk_service_label_mapping UNIQUE (org_id, service_name, adapter_type, label_key)
);

CREATE TABLE IF NOT EXISTS topology_candidate (
  id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id             BIGINT       NOT NULL DEFAULT 1,
  source             VARCHAR(64)  NOT NULL,
  note               VARCHAR(255),
  payload            CLOB         NOT NULL,
  status             VARCHAR(16)  NOT NULL DEFAULT 'pending',
  applied_version_id BIGINT       NULL,
  created_at         TIMESTAMP    NOT NULL
);


CREATE TABLE IF NOT EXISTS organization (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  name          VARCHAR(128) NOT NULL,
  slug          VARCHAR(128) NOT NULL,
  owner_user_id BIGINT,
  created_at    TIMESTAMP    NOT NULL,
  updated_at    TIMESTAMP    NOT NULL,
  CONSTRAINT uk_org_slug UNIQUE (slug)
);

CREATE TABLE IF NOT EXISTS org_member (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id     BIGINT      NOT NULL,
  user_id    BIGINT      NOT NULL,
  role       VARCHAR(16) NOT NULL DEFAULT 'viewer',
  created_at TIMESTAMP   NOT NULL,
  CONSTRAINT uk_org_member UNIQUE (org_id, user_id)
);

CREATE TABLE IF NOT EXISTS auth_session (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id        BIGINT   NOT NULL,
  current_org_id BIGINT,
  token_hash     CHAR(64) NOT NULL,
  created_at     TIMESTAMP NOT NULL,
  last_seen_at   TIMESTAMP NOT NULL,
  expires_at     TIMESTAMP NOT NULL,
  revoked_at     TIMESTAMP,
  CONSTRAINT uk_auth_session_token UNIQUE (token_hash)
);

CREATE TABLE IF NOT EXISTS org_invite (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id     BIGINT      NOT NULL,
  code_hash  CHAR(64)    NOT NULL,
  role       VARCHAR(16) NOT NULL DEFAULT 'viewer',
  created_by BIGINT      NOT NULL,
  expires_at TIMESTAMP   NOT NULL,
  max_uses   INT         NOT NULL DEFAULT 0,
  used_count INT         NOT NULL DEFAULT 0,
  revoked_at TIMESTAMP,
  created_at TIMESTAMP   NOT NULL,
  CONSTRAINT uk_org_invite_code UNIQUE (code_hash)
);