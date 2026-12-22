# Proposal

## Why

当前日志检索依赖 `ssh-log` 在每次诊断时按需 SSH 读取服务器日志文件：只能尾部抓取 2000/3000 行，没有集中索引，无法跨文件按时间窗口高效检索，也难以支撑生产级 RCA 对日志检索的扩展需求。实验床日志本身是结构化 JSON 行（含 `timestamp / level / service / traceId / spanId / durationMs / message`），适合由轻量采集器送进日志后端统一检索。

本变更在控制面本地 Docker 运行 Loki 作为日志后端，在数据面服务器只部署一个只读的轻量采集器（Fluent Bit），经 SSH 反向隧道推送日志；同时新增 `loki` 连接器适配器并接入现有能力路由，使 `logs.search` 可在不改动诊断工具和业务代码的前提下切换到 Loki，`ssh-log` 保留为显式回退。

## What Changes

- 本地控制面新增 Loki（Docker，宿主 loopback 13100 映射容器 3100，文件系统存储，7 天保留，健康检查）。
- 数据面服务器新增单个轻量采集器 Fluent Bit 容器：只读挂载日志目录，解析 JSON 日志，按 `service` 打标签，带磁盘缓冲，经 SSH 反向隧道推送至本机 Loki；不修改任何业务服务及日志配置。
- SSH 隧道脚本增加反向转发 `-R 127.0.0.1:3100:127.0.0.1:13100`，仅绑定服务器 loopback。
- 新增 `LokiConnectorAdapter`（类型 `loki`，能力 `logs.search`，真实源）：`probe` 调 `/ready`，`execute` 调 `/loki/api/v1/query_range`，支持服务标签映射、额外选择器、多关键字、时间窗、最新 N 条截断、可选租户与 Bearer 令牌。
- 配置 schema 增加 `loki` 字段：`baseUrl`（必填）、`tenant`、`bearerToken`（密钥）、`serviceLabel`、`extraSelector`；内置连接器清单新增「Loki 日志」。
- 默认日志源切换为 `loki`（端到端验证通过后执行），`ssh-log` 与 `logfile` 保留为可显式切换的回退源；现有组织路由不强制覆写，通过路由界面/接口切换。

## Capabilities

- Modified: `connector-registry`（Loki 连接器、schema 与路由可切换）
- Modified: `datasource-query`（Loki 日志检索与采集链路）

## Impact

- 后端：新增 `LokiConnectorAdapter`，修改 `ConnectorConfigSchemas`、`BuiltinConnectors`、`ConnectorService.initialConfig` 与默认路由配置。
- 部署：`infra/logging/` 新增本地 Loki 编排与服务器采集器配置/部署脚本；扩展 `ops-monitoring/tunnel.ps1`（运行时文件）。
- 文档/规格：README、OpenSpec 规格与本变更 VERIFICATION。
- 费用：0 元（不调用大模型）。
- 边界：服务器从「零新增常驻组件」调整为「新增一个只读轻量采集器容器」，其余业务服务零改动。
