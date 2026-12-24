# agent-tool-loop Specification (delta)

## ADDED Requirements

### Requirement: 告警上下文结构化呈现
诊断引擎构建模型上下文时 SHALL 以结构化字段渲染告警（告警名、服务、`metric`、`value`、`threshold`、状态与摘要），使模型能看到指标数值与阈值；MUST NOT 依赖原始负载顶层的扁平键。缺失的字段 MUST 明确标注为未知或不渲染，MUST NOT 伪造数值。

#### Scenario: 聚合格式告警在上下文中呈现指标与阈值
- **WHEN** 诊断负载中的告警含 `metric=process_cpu_usage`、`value=350`、`threshold=350`
- **THEN** 模型上下文的告警段落包含该指标名、数值与阈值

#### Scenario: 缺失字段不伪造
- **WHEN** 告警缺少数值或阈值
- **THEN** 上下文中该字段标注为未知或不渲染，不填入猜测值

## MODIFIED Requirements

### Requirement: 工具集与 Mock 标注
诊断引擎 SHALL 提供 `query_metrics`、`query_logs`、`get_service_state`、`get_trace`、`get_deploy_history` 五个工具；五个工具 MUST 全部通过 Java 工具网关获取数据，MUST NOT 在 Python 侧直接返回本地 Mock 结构。工具请求 MUST 携带当前事故标识（`X-Incident-Id`，无事故时可不带）；`get_trace` MUST 支持可选的 `start/end` 时间参数，未提供时由 Java 网关注入事故时间窗。Java 网关返回真实适配器数据时工具 MUST 原样保留 `mock=false`；工具 MUST NOT 自行补全或伪造 `mock=true` 占位结构；工具网关不可达或查询失败时 MUST 返回可读错误文本或保留网关的 `notObtained` 标注且不中断循环。

#### Scenario: 指标与日志工具返回真实数据
- **WHEN** 模型调用 `query_metrics` 或 `query_logs`
- **THEN** 工具通过 Java 工具网关查询并返回结构化观察

#### Scenario: 骨架工具显式标注 Mock
- **WHEN** 模型调用 `get_trace` 且该能力没有可用的真实数据
- **THEN** 工具观察保留网关返回的可读错误、空结果或 `notObtained` 标注，不出现 `mock=true` 的占位结构

#### Scenario: 不补全 Mock 占位
- **WHEN** 模型调用任一工具且网关返回失败、空结果或 `notObtained=true`
- **THEN** 工具观察保留可读错误或未获取标注，不出现 `mock=true` 的占位结构

#### Scenario: 真实源可用时返回非 Mock 数据
- **WHEN** 模型调用 `get_service_state`、`get_trace` 或 `get_deploy_history` 且真实适配器可用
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

### Requirement: 工具层保留溯源信息
诊断引擎工具层 SHALL 原样保留 Java 网关返回的溯源信息（适配器类型、连接器实例 ID 与实例名、环境、查询描述、时间窗、时间窗来源 `timeRangeSource`、请求时间窗 `requestedWindow`、生效时间窗 `effectiveWindow`、`windowClamped` 与 `clampReason`、`notObtained` 与 `notObtainedReason`、截断、部分失败与原因、耗时），MUST NOT 丢弃或改写这些字段。工具摘要 MUST 在摘要化后仍保留溯源与未获取标注，使模型与人复核都能看到证据来源与条件。

#### Scenario: 工具摘要保留溯源
- **WHEN** 模型调用 `query_logs` 且网关返回带溯源的结果
- **THEN** 工具返回的观察中仍可读到适配器类型、实例与环境、查询描述与时间窗

#### Scenario: 时间窗来源与未获取透传
- **WHEN** 网关返回 `timeRangeSource=incident`、`windowClamped=true` 或 `notObtained=true` 的结果
- **THEN** 工具摘要保留这些字段与原因，不被摘要化丢弃

#### Scenario: 部分失败如实呈现
- **WHEN** 网关返回 `partial=true` 的结果
- **THEN** 工具观察中保留部分失败标记与原因，不呈现为完全成功

### Requirement: 证据账本记录证据来源条件
诊断引擎证据账本 SHALL 在记录工具观察时保留溯源信息，证据的定位标识 MUST 优先使用查询描述与生效时间窗 `effectiveWindow`（缺省退回时间窗 `timeRange`），使每条证据可追溯到具体的实例与查询条件。未获取的工具观察 MUST 以 `not_obtained` 立场记录并保留 `notObtainedReason`。

#### Scenario: 证据定位标识使用查询条件
- **WHEN** 一轮工具调用完成且返回带溯源的观察
- **THEN** 生成的证据条目定位标识包含查询描述与生效时间窗，而不只是轮次编号

#### Scenario: 未获取观察记为 not_obtained
- **WHEN** 一轮工具调用返回 `notObtained=true` 与原因 `retention_exceeded`
- **THEN** 证据账本记录 `not_obtained` 立场条目并保留该原因

### Requirement: 告警与拓扑工具
诊断引擎 SHALL 提供 `query_alerts`（能力 `alerts.query`）与 `get_topology`（能力 `service.topology`）两个工具，均通过 Java 工具网关获取数据；网关返回真实数据时工具 MUST 原样保留 `mock=false` 与结构化字段（告警的 `metric`、`value`、`threshold`、状态），网关返回 `notObtained` 时 MUST 保留未获取标注与原因。

#### Scenario: 告警工具经网关查询
- **WHEN** 模型调用 `query_alerts`
- **THEN** 工具通过 Java 工具网关请求 `alerts.query` 能力并返回含结构化告警字段的观察

#### Scenario: 拓扑工具经网关查询
- **WHEN** 模型调用 `get_topology`
- **THEN** 工具通过 Java 工具网关请求 `service.topology` 能力并返回结构化观察；不可用时保留可读错误或 `notObtained` 标注
