# agent-tool-loop Specification

## MODIFIED Requirements

### Requirement: 工具集与 Mock 标注
诊断引擎 SHALL 提供 `query_metrics`、`query_logs`、`get_service_state`、`get_trace`、`get_deploy_history` 五个工具；五个工具 MUST 全部通过 Java 工具网关获取数据，MUST NOT 在 Python 侧直接返回本地 Mock 结构。工具请求 MUST 携带当前事故标识（`X-Incident-Id`，无事故时可不带）；`get_trace` MUST 支持可选的 `start/end` 时间参数。Java 网关返回真实适配器数据时 MUST 原样保留 `mock=false`；仅当能力无真实适配器时 MUST 由 Java 适配器返回带 `mock: true` 标注的占位结构，工具 MUST 原样保留该标注，MUST NOT 伪装为真实数据；工具网关不可达时 MUST 返回可读错误文本且不中断循环。

#### Scenario: 指标与日志工具返回真实数据
- **WHEN** 模型调用 `query_metrics` 或 `query_logs`
- **THEN** 工具通过 Java 工具网关查询并返回结构化观察

#### Scenario: 骨架工具显式标注 Mock
- **WHEN** 模型调用 `get_service_state` / `get_trace` / `get_deploy_history` 且对应能力没有真实适配器
- **THEN** 网关返回的结果含 `mock: true` 标注，工具摘要化后仍保留 `mock: true`

#### Scenario: 真实源可用时返回非 Mock 数据
- **WHEN** 模型调用 `get_service_state` / `get_trace` / `get_deploy_history` 且真实适配器可用
- **THEN** 工具返回含 `mock: false` 与真实来源的观察，不附加 Mock 占位

#### Scenario: 诊断任务透传事故标识
- **WHEN** 诊断任务为事故 12 调用任意工具
- **THEN** 工具网关请求头包含 `X-Incident-Id: 12`

#### Scenario: 五个工具均经工具网关
- **WHEN** 模型调用任意一个已注册工具
- **THEN** 工具通过 Java 工具网关 `POST /api/agent/tools/{tool}` 获取数据并返回结构化观察

#### Scenario: 网关不可达降级
- **WHEN** 工具网关未配置或不可达
- **THEN** 工具返回可读错误文本，循环继续
