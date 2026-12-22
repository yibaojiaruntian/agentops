# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `loki-log-source` 变更并通过 `openspec validate --all --strict`

## 2. 本地 Loki 与隧道

- [x] 2.1 新增 `infra/logging/docker-compose.yml`、`loki-config.yml`（宿主 loopback 13100 映射容器 3100、文件系统存储、7 天保留、healthcheck）
- [x] 2.2 扩展 `ops-monitoring/tunnel.ps1` 增加反向转发 `-R 127.0.0.1:3100:127.0.0.1:13100`，并在 README 记录启动方式

## 3. 服务器轻量采集器

- [x] 3.1 编写 Fluent Bit 配置（只读 `/logs/*/app.log`、JSON parser、service 标签、文件缓冲、Loki push 到 `127.0.0.1:3100`）与采集器 compose
- [x] 3.2 编写可复现部署脚本（scp 上传 + 远程启动/状态检查）与会话文档；说明部署边界调整
- [x] 3.3 在服务器 `118.31.111.236` 部署采集器并验证日志入库（`ops-log-collector` Up，6 个服务标签入库，内存约 3.6MiB）

## 4. 后端：Loki 适配器与连接器

- [x] 4.1 新增 `LokiConnectorAdapter`（probe `/ready`、`query_range`、LogQL 构造、关键字/时间窗、limit+1 截断与时间正序、tenant/bearer 请求头、错误不泄露令牌）
- [x] 4.2 `ConnectorConfigSchemas` 增加 `loki` 字段；`BuiltinConnectors` 增加「Loki 日志」；`ConnectorService.initialConfig` 与项目模板支持 `datasources.loki.baseUrl`
- [x] 4.3 后端测试：内置 HTTP stub 验证 probe、查询参数与请求头、响应解析、截断、错误、无 baseUrl、密钥不泄露；schema 测试；路由测试（loki 可选且可切换）

## 5. 本地联调与端到端验证

- [x] 5.1 启动本地 Docker Loki 与本地 Fluent Bit 喂真实日志，验证 `/ready`、标签、时间戳与查询
- [x] 5.2 控制台连接器 connect/probe 成功，路由切到 `loki`，同一查询对比 `ssh-log` 与 `loki` 返回结构（最新 5 条时间戳一致）
- [x] 5.3 切回 `ssh-log` 验证显式回退；验证失败场景返回可读错误且不静默换源（停 Loki 实测 + 恢复续传 8 条）

## 6. 默认路由切换与文档

- [x] 6.1 端到端验证通过后把 `logs.search` 默认路由切换为 `loki`（模板 + 默认组织迁移说明），保留 `ssh-log` 回退
- [x] 6.2 更新 README（Loki 架构、启动、采集器、适配器配置与路由切换）
- [x] 6.3 全量门禁（Java/Python/前端/OpenSpec）、写 VERIFICATION、归档并提交
