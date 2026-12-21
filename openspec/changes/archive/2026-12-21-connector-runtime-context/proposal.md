# Proposal

## Why

连接器层已经完成真实适配器与按能力路由，但运行时状态模型仍是“单组织演示级”的：

- `PrometheusConnectorAdapter` 把 `baseUrl` 保存在单例可变字段 `configuredBaseUrl`，多个组织依次保存配置时后者覆盖前者；并发查询时还会出现租户串扰；
- `ssh-log`、`logfile`、`docker-state`、`docker-deploy` 等适配器直接读取全局 `ProjectConfig`，连接器配置虽然已按 `org_id` 落库，但查询时并不真正使用该组织的配置；
- `ConnectorRoutingService` 的路由是全局内存 Map，A 工作空间切换日志适配器会影响 B 工作空间，重启后还会丢失；
- 适配器依赖 `ThreadLocal`/全局配置的组合方式在异步任务、调度线程中容易拿错组织。

这些问题会直接阻断后续 Phase 2 的新用户引导、连接器配置表单和多源切换演示，也存在跨工作空间配置/密钥串用的风险。需要先把连接器运行时契约收敛为“**无状态适配器 + 每次调用显式传入不可变 `ConnectorContext` + 按工作空间持久化路由**”。

## What Changes

- 新增不可变 `ConnectorContext`（`orgId`、`connectorId`、`connectorName`、`adapterType`、`config`），提供只读取值与密钥脱敏 `toString`；
- 调整 `ConnectorAdapter` 契约：`probe(ConnectorContext)` 与 `execute(QueryRequest, ConnectorContext)`；适配器不再直接读取全局 `ProjectConfig`，不再保留租户相关的可变实例字段；
- `ConnectorService` 在每次探测/查询时按 `orgId + 适配器类型` 读取该组织的连接器配置，构造不可变上下文快照并传入适配器；`saveConfig` 只写库，不再修改适配器单例字段；已有内置连接器缺失配置键时在初始化/同步阶段补齐（已有键不覆盖）；
- 组合型适配器 `docker-state` 通过无状态 `ConnectorContextResolver` 解析同组织的 Prometheus 连接器上下文，不共享全局 Prometheus 配置；
- `ConnectorRoutingService` 改为按组织持久化路由（新表 `connector_route`），路由查询/切换接口保持路径与响应结构不变；显式路由失败不回退、`auto` 真实优先的既有语义保持不变；
- 增加并发隔离测试计划与测试用例：顺序覆盖、真正并发交错、请求中配置变更快照、路由隔离、密钥不泄露、工具网关按事故组织隔离；
- 本 change 不包含：连接器配置 schema/前端引导页、新适配器（Loki/Nacos 等）、能力注册表重写、Nacos/Jaeger 接入、真实 LLM 调用。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `connector-registry`：适配器契约无状态化、`ConnectorContext` 注入、按组织持久化路由与并发隔离。
- `datasource-query`：查询按工作空间解析连接器配置，跨工作空间并发与顺序隔离，组合适配器使用同组织指标配置。

## Impact

- **Java 主代码**：新增 `ConnectorContext`、`ConnectorContextResolver`；改造 `ConnectorAdapter`、`ConnectorService`、`ConnectorRoutingService`、`ConnectorController` 与全部内置适配器（`prometheus` / `ssh-log` / `logfile` / `log-trace` / `docker-state` / `docker-deploy` / 骨架适配器）；新增路由 Mapper/XML。
- **数据库**：新增 `connector_route(org_id, capability, adapter_type, updated_at)`，主键 `(org_id, capability)`；更新 `infra/db/init.sql` 与测试 `schema-h2.sql`，提供 `infra/db/migrate-connector-route.sql`。
- **测试**：新增上下文/密钥/并发隔离测试；改造既有适配器与 `ConnectorServiceTest` / `ConnectorRoutingServiceTest` / 工具网关测试；运行 Java、Python、前端全量门禁。
- **文档**：更新 README 的连接器配置/路由说明与 `VERIFICATION.md`（并发测试结果、命令与边界）。
- **费用**：不调用真实大模型，费用 0 元；测试使用 H2、假 `SshCommandExecutor` 与本地假 HTTP，不访问真实服务器。
