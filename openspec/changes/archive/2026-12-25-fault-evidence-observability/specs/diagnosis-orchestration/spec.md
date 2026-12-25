# diagnosis-orchestration Specification (delta)

## MODIFIED Requirements

### Requirement: 工具网关
系统 SHALL 提供 `POST /api/agent/tools/{tool}` 工具网关，把 Agent 的工具调用映射到连接器能力查询（`query_metrics` → 指标查询、`query_logs` → 日志检索、`get_trace` → 调用链能力、`get_service_state` → 服务状态能力、`get_deploy_history` → 部署历史能力、`query_alerts` → 告警查询、`get_topology` → 拓扑能力），并保留连接器返回的 `mock` 标注与 `provenance`、`notObtained`、`notObtainedReason` 字段。网关 MUST 保留模型显式提供的 `start/end` 并标记 `timeRangeSource=model`；缺失时 MUST 按 `X-Incident-Id` 对应事故的 `started_at` 与 `resolved_at` 注入事故时间窗并标记 `timeRangeSource=incident`（仅 `metrics.query`、`logs.search`、`trace.query`、`alerts.query`、`service.state`，`deploy.history`、`service.topology` 不注入）。时间格式非法、`start > end` 或时间晚于当前超过 60 秒 MUST 返回参数校验错误（HTTP 400）。未知工具 MUST 返回错误。

#### Scenario: 指标工具映射
- **WHEN** Agent 调用 `query_metrics` 并传入 service、metric 与时间窗口
- **THEN** 网关返回连接器的指标查询结果（含 `mock` 标注与溯源）

#### Scenario: 缺失时间窗时注入事故时间窗
- **WHEN** Agent 调用 `query_metrics` 未传 start/end 且携带 `X-Incident-Id: 12`
- **THEN** 网关按事故 12 的时间窗发起查询，响应溯源标记 `timeRangeSource=incident`

#### Scenario: 非时间序列能力不注入
- **WHEN** Agent 调用 `get_topology` 或 `get_deploy_history` 且未传时间参数
- **THEN** 网关不注入事故时间窗

#### Scenario: 非法时间参数被拒绝
- **WHEN** Agent 调用任一工具时传入非法时间格式、`start > end` 或超过未来容忍的时间
- **THEN** 网关返回参数校验错误（HTTP 400），不发起数据源查询

#### Scenario: 未知工具拒绝
- **WHEN** Agent 调用未注册的工具名
- **THEN** 返回明确的错误信息
