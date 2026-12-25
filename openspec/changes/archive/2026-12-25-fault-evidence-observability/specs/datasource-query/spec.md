# datasource-query Specification (delta)

## MODIFIED Requirements

### Requirement: 事故时间窗注入
系统 SHALL 在工具网关保留模型显式提供的 `start/end` 并标记 `timeRangeSource=model`；时间窗缺失且请求携带有效事故标识时，系统 MUST 使用事故 `started_at` 与 `resolved_at` 计算时间窗 `[started_at - preMargin, min(resolved_at 或当前时间, started_at + maxWindow) + postMargin]` 并标记 `timeRangeSource=incident`，`preMargin` 与 `postMargin` 默认 60 秒、`maxWindow` 默认 10 分钟且均可配置。结束时间受 `started_at + maxWindow` 截断时，溯源 MUST 标注 `windowClamped=true` 与 `clampReason=max_window`。时间窗注入 MUST 作用于 `metrics.query`、`logs.search`、`trace.query`、`alerts.query`、`service.state`，`deploy.history`、`service.topology` MUST NOT 注入；无时间窗也无事故上下文时 MUST 标记 `timeRangeSource=default`。

#### Scenario: 缺失时间窗时按事故窗口注入
- **WHEN** 模型调用 `query_metrics` 未传 `start/end`，请求携带事故 12，其 `started_at=2026-12-22 08:57:07`、`resolved_at` 为空，且当前时间晚于 `started_at + 10min`
- **THEN** 查询生效窗口为 `[2026-12-22 08:56:07, 2026-12-22 09:08:07]`，溯源标记 `timeRangeSource=incident`

#### Scenario: 模型显式时间窗优先
- **WHEN** 模型调用 `query_logs` 显式传入 `start` 与 `end`
- **THEN** 查询使用模型传入的时间窗且溯源标记 `timeRangeSource=model`，不被事故窗口覆盖

#### Scenario: 超过最大窗口被截断
- **WHEN** 事故 `resolved_at` 距 `started_at` 超过 `maxWindow`
- **THEN** 生效窗口结束时间截断为 `started_at + maxWindow + postMargin`，溯源标记 `windowClamped=true` 与 `clampReason=max_window`

#### Scenario: 非时间序列能力不注入时间窗
- **WHEN** 模型调用 `get_topology` 或 `get_deploy_history` 且未传时间参数
- **THEN** 不注入事故时间窗，溯源 `timeRangeSource=default`

## ADDED Requirements

### Requirement: 服务状态故障证据与相对基线
系统 SHALL 在服务状态查询中提供故障判据证据：`cpuWindowPeakPercent`（服务窗口内 `process_cpu_usage` 峰值百分比）、`cpuPeerMedianPeakPercent`（同一窗口内其他受管服务 `process_cpu_usage` 峰值的中位数）、`cpuRelativeRatio`（目标服务峰值除以其同窗口其他服务峰值中位数的比值）、`containerMemoryPeakMb`（容器 cgroup 内存窗口峰值）、`containerShmemPeakMb`（容器 tmpfs/shmem 窗口峰值）与 `containerMemoryLimitMb`（容器内存上限）；既有 `cpuPercent`、`memoryMb` 字段 MUST 保持兼容。CPU 与内存统计 MUST 取事故时间窗（或模型显式时间窗）内的峰值或统计值，MUST NOT 只返回查询当刻的最后一个采样点。任一指标在窗口内不存在、查询失败或分母不大于 0 时，对应字段 MUST 为 null 并在溯源或说明中标注未获取，MUST NOT 以 0 或猜测值填充。容器内存与 shmem 数据 MUST 来自 Prometheus 采集的服务容器内存指标（`process_container_memory_used_bytes`、`process_container_memory_shmem_bytes`、`process_container_memory_limit_bytes`），并在实验床采集脚本的 `metrics.csv` 中同样落盘。

#### Scenario: 服务状态查询绑定事故时间窗
- **WHEN** 模型调用 `get_service_state` 未传时间参数且请求携带事故标识
- **THEN** 网关按事故时间窗查询服务状态指标，溯源标记 `timeRangeSource=incident`

#### Scenario: CPU 注入窗口返回峰值与相对倍数
- **WHEN** 事故窗口内目标服务 `process_cpu_usage` 峰值为 0.55，其他服务峰值为 0.21、0.18 等且中位数为 0.20
- **THEN** 服务状态返回 `cpuWindowPeakPercent=55.0`、`cpuPeerMedianPeakPercent=20.0`、`cpuRelativeRatio=2.75`，且 `mock=false`

#### Scenario: 内存注入窗口返回容器内存与 shmem 峰值
- **WHEN** 事故窗口内目标服务容器 shmem 峰值为 60MB、容器内存峰值为 350MB、内存上限为 380MB
- **THEN** 服务状态返回 `containerShmemPeakMb=60.0`、`containerMemoryPeakMb=350.0`、`containerMemoryLimitMb=380.0`

#### Scenario: 指标缺失如实标注且不填零
- **WHEN** Prometheus 中没有目标服务的 `process_container_memory_shmem_bytes` 序列
- **THEN** `containerShmemPeakMb` 为 null 且结果标注该项未获取，不以 0 充当正常
