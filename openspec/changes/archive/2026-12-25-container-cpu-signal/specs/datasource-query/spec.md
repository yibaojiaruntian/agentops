# datasource-query Specification (delta)

## ADDED Requirements

### Requirement: 容器级 CPU 服务状态证据

系统 SHALL 在服务状态查询中提供容器级 CPU 证据字段：`containerCpuUsagePeakCores`（事故时间窗内由 PromQL `rate(process_container_cpu_usage_seconds[1m])` 按原始抓取样本计算的容器 cgroup CPU 用量最大速率，单位核）、`containerCpuQuotaCores`（窗口内生效的最小正配额核数，无限配额时为 null）、`containerCpuSaturationPeakPercent`（窗口用量峰值除以配额再乘 100，配额缺失或不大于 0 时为 null）、`containerCpuPeerMedianPeakCores`（同一窗口内其他受管服务容器 CPU 峰值核数的中位数）、`containerCpuRelativeRatio`（目标服务峰值除以其同窗口其他服务峰值中位数，分母不大于 0 时为 null）与 `containerCpuThrottledRatioPercent`（窗口内被 CFS 节流周期增量占周期增量的百分比）。容器 CPU 证据 MUST 来自 Prometheus 中的 `process_container_cpu_usage_seconds`、`process_container_cpu_quota_cores`、`process_container_cpu_periods` 与 `process_container_cpu_throttled_periods` 序列，并在实验床采集脚本的 `metrics.csv` 中落盘。既有 JVM `process_cpu_usage` 相关字段 MUST 保持兼容并仅作为辅助证据。容器 CPU 用量速率 MUST 由 PromQL `rate()[1m]` 按原始抓取样本计算，MUST NOT 直接对区间查询返回的步长对齐点差分（避免 5s 抓取在 2s 步长网格上被放大）。配额 MUST 取窗口内最小正配额，MUST NOT 取恢复后的窗口末值冲淡注入期间饱和率。任一容器 CPU 指标缺失、查询失败、无限配额、数据点不足或分母不大于 0 时，对应字段 MUST 为 null 并在溯源或说明中标注未获取，MUST NOT 以 0 或猜测值填充。

#### Scenario: 受配额限制的注入窗口返回容器 CPU 证据
- **WHEN** 事故窗口内目标服务容器 CPU 配额为 0.7 核，由 `rate()[1m]` 计算的容器 CPU 用量峰值约为 0.68 核，节流周期增量占周期增量超过 50%
- **THEN** 服务状态返回 `containerCpuUsagePeakCores≈0.68`、`containerCpuQuotaCores=0.7`、`containerCpuSaturationPeakPercent≈97`、`containerCpuThrottledRatioPercent>50`，且 `mock=false`

#### Scenario: 按抓取样本计算速率，不受查询步长影响
- **WHEN** Prometheus 每 5s 抓取一次，查询窗口步长为 2s，目标容器配额 0.7 核且注入期间用量顶满配额
- **THEN** `containerCpuUsagePeakCores` 与 `containerCpuQuotaCores=0.7` 的比值对应的 `containerCpuSaturationPeakPercent` 约为 99%–100%，不得出现约 1.75 核 / 250% 这类步长差分虚高

#### Scenario: 窗口内含恢复后配额不冲淡饱和率
- **WHEN** 事故窗口内目标容器配额先被收紧到 0.7 核并打满，随后恢复为 2.0 核
- **THEN** `containerCpuQuotaCores=0.7` 且 `containerCpuSaturationPeakPercent≈99.93`，不得取窗口末值 2.0 把饱和率冲淡到约 35%

#### Scenario: 无限配额容器不伪造饱和率
- **WHEN** 目标服务容器运行在无限 CPU 配额下（`cpu.max` 为 `max`），窗口内有 CPU 用量但无配额
- **THEN** `containerCpuUsagePeakCores` 返回实测峰值，`containerCpuQuotaCores` 与 `containerCpuSaturationPeakPercent` 为 null，结果标注配额未获取，不以 0 或 100 填充

#### Scenario: 跨服务容器 CPU 相对基线
- **WHEN** 窗口内目标服务容器 CPU 峰值核数为 0.68，其他受管服务峰值核数为 0.02、0.01、0.01，其中位数为 0.01
- **THEN** 服务状态返回 `containerCpuPeerMedianPeakCores=0.01` 与 `containerCpuRelativeRatio=68`，且不除零

#### Scenario: 容器 CPU 指标缺失如实标注
- **WHEN** Prometheus 中没有目标服务的 `process_container_cpu_usage_seconds` 序列，或周期序列在窗口内无增量
- **THEN** 对应容器 CPU 字段为 null 且 provenance `partialReason` 包含容器 CPU 未获取原因，不填 0

#### Scenario: JVM 字段保留为辅助证据
- **WHEN** 查询服务状态且 JVM 与容器 CPU 指标均可用
- **THEN** 结果同时保留 `cpuPercent`、`cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio` 等 JVM 字段与新增容器 CPU 字段，两者语义独立且不互相覆盖
