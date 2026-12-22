-- 连接器实例模型与实例路由（幂等迁移，适用于 MySQL 8 已有库）
USE agentops;

-- connector.adapter_type
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='connector' AND COLUMN_NAME='adapter_type');
SET @s := IF(@c=0, 'ALTER TABLE connector ADD COLUMN adapter_type VARCHAR(64) NOT NULL DEFAULT '''' AFTER provider', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- connector.environment
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='connector' AND COLUMN_NAME='environment');
SET @s := IF(@c=0, 'ALTER TABLE connector ADD COLUMN environment VARCHAR(32) NOT NULL DEFAULT ''default'' AFTER adapter_type', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- connector_route.connector_id
SET @c := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='agentops' AND TABLE_NAME='connector_route' AND COLUMN_NAME='connector_id');
SET @s := IF(@c=0, 'ALTER TABLE connector_route ADD COLUMN connector_id BIGINT NULL AFTER adapter_type', 'SELECT 1');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

-- 回填内置连接器的显式 adapter_type（按内置清单名称映射；用户自定义实例保持原值）
UPDATE connector SET adapter_type = CASE name
  WHEN 'Prometheus 指标' THEN 'prometheus'
  WHEN 'Loki 日志' THEN 'loki'
  WHEN '日志文件检索' THEN 'logfile'
  WHEN '远程日志检索' THEN 'ssh-log'
  WHEN '调用链重建' THEN 'log-trace'
  WHEN '服务状态' THEN 'docker-state'
  WHEN '部署历史' THEN 'docker-deploy'
  WHEN 'PagerDuty 告警' THEN 'pagerduty'
  WHEN '编排执行' THEN 'orchestrator'
  WHEN '代码变更' THEN 'github'
  WHEN '通知渠道' THEN 'feishu'
  ELSE adapter_type END
WHERE adapter_type IS NULL OR adapter_type = '';
