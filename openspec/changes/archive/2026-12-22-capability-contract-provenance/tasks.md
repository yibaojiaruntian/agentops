# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `capability-contract-provenance` 变更（proposal/design/tasks/spec delta）并通过 `openspec validate --all --strict`

## 2. 能力契约（Java）

- [x] 2.1 `Query` 增加 `CAP_ALERTS`、`CAP_TOPOLOGY` 能力标识与 `AlertItem`/`TopologyNode`/`TopologyEdge`/`TopologyPayload` 载荷结构；`QueryResult` 新增 `alerts`/`topology` 字段与 `ofAlerts`/`ofTopology` 工厂，保留既有构造与工厂
- [x] 2.2 `QueryResult` 新增 `provenance` 字段与 `withProvenance`；新增 `Provenance` record（adapterType/connectorId/connectorName/environment/query/timeRange/timeRangeDefaulted/latencyMs/partial/partialReason/fetchedAt），`toString` 不含配置值
- [x] 2.3 `ConnectorAdapter` 增加带默认实现的 `describeQuery(request, context)`；Prometheus/Loki/ssh-log/logfile/docker-state/docker-deploy/log-trace 覆写为可公开查询描述（不含配置值）
- [x] 2.4 `ConnectorRoutingService.CAPABILITIES` 扩展为 7 项；`ensureInitialized` 为新能力补 `auto` 路由且不覆盖既有路由

## 3. 溯源填充与骨架适配器

- [x] 3.1 `ConnectorService.executeRoute` 统一包装 provenance：解析实际实例（实例目标用该行，适配器类型/auto 用默认实例）、记录生效时间窗与是否补齐默认窗口、耗时、截断与部分失败；不写入任何配置值
- [x] 3.2 `docker-state` 部分子查询失败时置 `partial=true` 与 `partialReason`（由现有 `metricError` 升级），不再整体失败
- [x] 3.3 新增 `alerts.query` 与 `service.topology` 骨架适配器（`alert-source` / `service-catalog`，`mock=true`、`priority=900`），分别返回占位告警与空拓扑结构，绝不伪造真实数据

## 4. 接口与工具层

- [x] 4.1 `ConnectorController` 与 `AgentToolController` 响应包含溯源字段与新增载荷；工具网关新增 `query_alerts` → `alerts.query`、`get_topology` → `service.topology` 映射
- [x] 4.2 预检接口对 7 项能力可用，响应目标与试查摘要携带 provenance（含 connectorId/environment）
- [x] 4.3 Python：工具摘要与 `evidence_ledger` 保留 provenance，证据 locator 优先使用 query + timeRange；`tools.py` 注册新工具

## 5. 前端

- [x] 5.1 路由能力顺序表补 `alerts.query` 与 `service.topology`；预检弹窗展示溯源信息（实例/环境/查询条件/时间窗/耗时/部分失败），Mock 与骨架如实标注

## 6. 测试与收尾

- [x] 6.1 Java 测试：契约工厂与兼容、provenance 字段与实例解析、describeQuery 不含配置值、7 项能力路由补齐、骨架适配器 mock 标注、部分失败、工具网关新映射与权限
- [x] 6.2 前端测试：7 项能力路由渲染、预检溯源展示、骨架/部分失败标注、既有用例兼容
- [x] 6.3 Python 测试：摘要保留 provenance、证据 locator 使用 query/timeRange、新工具注册
- [x] 6.4 全量门禁（Java/前端/Python/OpenSpec）+ 本机端到端实测（7 项能力路由、骨架预检与查询、溯源字段核对）
- [x] 6.5 更新 README 与 VERIFICATION，归档并提交
