# agent-tool-loop Specification (delta)

## ADDED Requirements

### Requirement: CPU 主判据使用容器级 CPU 指标

诊断提示词与 `get_service_state` 摘要 SHALL 以容器级 CPU 指标作为 CPU 类故障的主判据：系统提示词 MUST 要求模型优先查看 `containerCpuSaturationPeakPercent`、`containerCpuUsagePeakCores`、`containerCpuQuotaCores`、`containerCpuThrottledRatioPercent` 以及跨服务相对基线 `containerCpuPeerMedianPeakCores` / `containerCpuRelativeRatio`，并允许使用 `query_metrics` 查询容器 CPU 指标；工具摘要 MUST 展示上述 6 个字段。JVM `process_cpu_usage` 相关字段（`cpuPercent`、`cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio`）MUST 仅作为辅助证据，MUST NOT 作为 CPU 故障主判据或据此排除 `cpu`。容器 CPU 字段缺失时提示词 MUST 引导模型写入 `not_obtained`，MUST NOT 把缺失当作 CPU 正常或据此排除 `cpu`。

#### Scenario: 提示词以容器 CPU 为主判据
- **WHEN** 构造初始 messages
- **THEN** system 提示词包含容器级 CPU（饱和率、用量峰值、配额、节流占比、跨服务相对基线）为主判据、JVM `process_cpu_usage` 仅辅助且不得作为主判据的明确指引

#### Scenario: 服务状态摘要包含容器 CPU 字段
- **WHEN** 网关返回含 `containerCpuUsagePeakCores=0.68`、`containerCpuQuotaCores=0.7`、`containerCpuSaturationPeakPercent=97.14`、`containerCpuThrottledRatioPercent=78.5` 的服务状态
- **THEN** 工具观察摘要包含这些字段及其数值，且同时保留 JVM 辅助字段

#### Scenario: 容器 CPU 缺失写入未获取
- **WHEN** 服务状态中的容器 CPU 字段为 null
- **THEN** 工具观察显示缺失/未获取，提示词要求模型写入 `not_obtained` 而不是当作正常
