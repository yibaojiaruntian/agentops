# 验证报告：能力契约与查询溯源（capability-contract-provenance）

验证时间：2026-12-22。费用：0 元（不调用大模型）。

## 1. 能力契约

- `Query.CAPABILITIES` 定义 7 项能力（原 5 项 + `alerts.query` + `service.topology`）；`ConnectorRoutingService.CAPABILITIES` 改为直接引用该清单（单一真相源，新增单元测试断言两者相等）。
- 新增载荷：`AlertItem`（指纹/告警名/服务/级别/状态/开始时间/摘要/标签）、`TopologyNode`/`TopologyEdge`/`TopologyPayload`（节点与依赖边，`empty(source)` 工厂）。
- `QueryResult` **加法式扩展**：保留既有 10 个字段与 10 参构造、既有静态工厂；新增 `alerts`、`topology`、`provenance` 与 `ofAlerts`/`ofTopology`/`withProvenance`/`withPartial`。既有 10 参构造委托到 13 参构造，新字段取默认值（空列表/null）。
- `Provenance` record：`adapterType / connectorId / connectorName / environment / query / timeRange / timeRangeDefaulted / latencyMs / partial / partialReason / fetchedAt`，`toString` 只输出条件与元信息。

## 2. 溯源填充

- `ConnectorAdapter` 新增带默认实现的 `describeQuery(request, context)`（未实现返回空串，既有适配器与测试替身无需改动）；Prometheus（PromQL）、Loki（LogQL 选择器）、ssh-log（远程命令摘要）、logfile（rootDir 与服务）、docker-state、docker-deploy、log-trace 均覆写。
- `ConnectorService.executeRoute` 统一包装溯源：`instance:<id>` 用该实例行，适配器类型/`auto` 用解析出的默认实例行；记录生效时间窗与 `timeRangeDefaulted`、`latencyMs`、适配器给出的 `partial`/`partialReason`。
- 预检摘要 `PreflightQuery` 新增 `provenance` 字段（保留 9 参兼容构造），`current` 与 `candidate` 均携带。

## 3. 部分失败与骨架适配器

- `docker-state`：容器事实成功、Prometheus 指标失败时改为 `partial=true` + `partialReason`，保留已获取的 `serviceStates`（不再整体 `error`）；对应既有测试改为断言部分失败语义。
- 新增骨架适配器 `alert-source`（`alerts.query`）与 `service-catalog`（`service.topology`）：`mock()=true`、`priority=900`；分别返回一条占位告警与空节点/边拓扑，不伪造真实数据。

## 4. 接口与工具层

- `ConnectorController` 与 `AgentToolController` 响应新增 `alerts`/`topology`/`provenance`；工具网关新增 `query_alerts`、`get_topology` 映射（`Map.ofEntries`，共 7 个工具）。
- Python：`tools.py` 新增 `query_alerts`/`get_topology` 与对应摘要；`_call_gateway` 统一把 `provenance` 附加到摘要；`evidence_ledger` 的定位标识优先使用 `query` 与 `timeRange`（部分失败附原因），无溯源时回退参数摘要。
- 前端：路由能力顺序表与标签补 `alerts.query`（告警查询）与 `service.topology`（拓扑与服务目录）；对未接真实源的能力在路由行标注「未接真实源」；预检弹窗新增「查询溯源」区块（适配器、实例与 ID、环境、查询条件、时间窗与「后端补齐默认窗口」标记、耗时、部分失败与原因），旧后端无 `provenance` 时不渲染该区块。

## 5. 测试

| 层 | 结果 |
| --- | --- |
| Java 全量 | 51 套件 / **306 tests passed**（新增 `CapabilityContractProvenanceTest` 9 个、工具网关新增 3 个） |
| 前端全量 | 18 文件 / **166 tests passed**（连接器页 30，新增 7 项能力渲染、溯源展示、旧响应兼容、骨架标注） |
| Python | ruff `All checks passed!`；pytest **102 passed**（新增工具注册/摘要保留溯源/证据定位 8 个） |
| OpenSpec | `openspec validate --all --strict` → **19 passed, 0 failed** |

## 6. 端到端实测（本机控制台 8088 + MySQL 8，默认组织 1）

- 路由与实例：`GET /api/connectors/routes` 返回 **7 项能力**，`instances` 亦覆盖 7 项（`alerts.query` 与 `service.topology` 补齐 `auto`，既有 5 项路由未被覆盖）。
- 真实源溯源：`logs.search`（路由 `loki`）→ `source=loki`、`mock=false`、`provenance.adapterType=loki`、`connectorId=305`、`environment=default`、`query={service="product-service"}`、`timeRange=默认窗口`、`timeRangeDefaulted=true`、`latencyMs=96`、`partial=false`。
- 骨架能力：`POST /api/agent/tools/query_alerts` → `capability=alerts.query`、`mock=true`、1 条 `MockAlert` 占位、`provenance.adapterType=alert-source`；`get_topology` → `mock=true`、0 节点 0 边。
- 预检：`alerts.query` 目标 `alert-source` → `switchable=true`、`candidate.mock=true`、`candidate.provenance.adapterType=alert-source`；`logs.search` 目标 `loki` → `candidate.provenance` 带 `connectorId=305`、`environment=default`、`query`、`timeRange` 与 `latencyMs`。
- 组合能力：`get_service_state`（`docker-state`）返回 1 条容器事实、`partial=false`；指标子查询失败路径由单元测试覆盖（`partial=true` + 原因 + 保留容器事实）。
- 密钥边界：新增测试断言含 `bearerToken` 的实例查询后 `Provenance.toString()` 不含令牌与配置地址；`describeQuery` 输出不含 `baseUrl`/令牌。

## 7. 兼容性与遗留

- 既有 5 项能力返回形状、静态工厂与 10 参构造保持可用；前端对旧响应（无 `instances`/`provenance`）按空值处理并回退展示。
- 显式路由失败不回退、不静默换源/回退 Mock 的语义未变；`auto` 仍只使用真实适配器默认实例，仅当能力无真实适配器时才命中骨架。
- 本变更**不接真实告警源与真实拓扑源**（按用户确认：先定契约不接适配器）；不改库表结构；不做服务目录与标签映射（下一变更）。
- 已知限制：骨架适配器的占位数据在界面与 Agent 观察中均标注 `mock=true`，不得作为真实证据使用。
