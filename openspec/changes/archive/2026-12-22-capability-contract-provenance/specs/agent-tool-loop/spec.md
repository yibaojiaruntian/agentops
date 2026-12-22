# agent-tool-loop Specification (delta)

## ADDED Requirements

### Requirement: 工具层保留溯源信息
诊断引擎工具层 SHALL 原样保留 Java 网关返回的溯源信息（适配器类型、连接器实例 ID 与实例名、环境、查询描述、时间窗、截断、部分失败与原因、耗时），MUST NOT 丢弃或改写这些字段。工具摘要 MUST 在摘要化后仍保留溯源，使模型与人复核都能看到证据来源与条件。

#### Scenario: 工具摘要保留溯源
- **WHEN** 模型调用 `query_logs` 且网关返回带溯源的结果
- **THEN** 工具返回的观察中仍可读到适配器类型、实例与环境、查询描述与时间窗

#### Scenario: 部分失败如实呈现
- **WHEN** 网关返回 `partial=true` 的结果
- **THEN** 工具观察中保留部分失败标记与原因，不呈现为完全成功

### Requirement: 证据账本记录证据来源条件
诊断引擎证据账本 SHALL 在记录工具观察时保留溯源信息，证据的定位标识 MUST 优先使用查询描述与时间窗，使每条证据可追溯到具体的实例与查询条件。

#### Scenario: 证据定位标识使用查询条件
- **WHEN** 一轮工具调用完成且返回带溯源的观察
- **THEN** 生成的证据条目定位标识包含查询描述与时间窗，而不只是轮次编号

### Requirement: 告警与拓扑工具
诊断引擎 SHALL 提供 `query_alerts`（能力 `alerts.query`）与 `get_topology`（能力 `service.topology`）两个工具，均通过 Java 工具网关获取数据；网关返回占位结构时工具 MUST 原样保留 `mock=true` 标注。

#### Scenario: 告警工具经网关查询
- **WHEN** 模型调用 `query_alerts`
- **THEN** 工具通过 Java 工具网关请求 `alerts.query` 能力并返回结构化观察

#### Scenario: 拓扑工具经网关查询
- **WHEN** 模型调用 `get_topology`
- **THEN** 工具通过 Java 工具网关请求 `service.topology` 能力并返回结构化观察，占位结果保留 `mock=true`
