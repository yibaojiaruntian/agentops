# Design: 容器级 CPU 主判据（container-cpu-signal）

## Context

- 实验床 6 个 Java 服务运行在 Docker 容器中，容器内 `/sys/fs/cgroup` 为 cgroup v2（`0::/`），存在 `cpu.stat` 与 `cpu.max`；v1 回退文件为 `cpuacct.usage`、`cpu.cfs_quota_us`/`cpu.cfs_period_us` 与 `cpu/stat`。
- 正常容器 `NanoCpus=0`（无配额），`cpu.max` 为 `max 100000`；CPU 注入 `docker update --cpus 0.7` 后 `cpu.max` 为 `70000 100000`，即 0.7 核。
- 现有 `ServiceCpuHigh` 规则为 `process_cpu_usage > 0.35`；`DockerServiceStateConnectorAdapter` 只查 `up`、`process_cpu_usage`、`jvm_memory_used_bytes` 及容器内存等指标。
- `common-lib` 已有容器内存读取器（`CgroupMemoryReader` + `ContainerMemoryMetrics`）与对应模式；本变更沿用同一模式。

## Goals / Non-Goals

**Goals:**

- 用容器级 cgroup 事实判断 CPU 配额饱和与 CFS 节流，避免依赖 JVM 进程级指标做 CPU 主判据。
- 把容器级 CPU 字段暴露到 `service.state` 与诊断摘要/提示词，使 Agent 能看到「用量峰值 / 配额 / 饱和率 / 节流占比」。
- 兼容既有字段、构造与旧调用方，不修改输出契约枚举。

**Non-Goals:**

- 不新增数据面容器，不调整 compose 内存预算。
- 不改 CPU 注入脚本的 1-70 硬上限与恢复语义。
- 不替换或删除 JVM 指标（仍保留为辅助证据与兼容字段）。
- 不改造旧 `ops-console`（legacy，alertmanager 模式下轮询关闭）。

## Decisions

### 1. cgroup 读取与 NaN 语义

新增 `CgroupCpuReader`：

- cgroup v2：读 `cpu.stat` 的 `usage_usec`、`nr_periods`、`nr_throttled`、`throttled_usec`；读 `cpu.max`，首字段为 `max` 表示无配额，返回 NaN。
- cgroup v1 回退：读 `cpuacct.usage`（纳秒）、`cpu.cfs_quota_us` / `cpu.cfs_period_us`（quota < 0 或无限制返回 NaN）、`cpu/stat` 的 `nr_periods` / `nr_throttled` / `throttled_time`。
- 文件缺失、非法数字或无上限一律返回 NaN / 缺失，不以 0 冒充正常；Gauge 在抓取时读取。

### 2. 五个 Micrometer Gauge

`ContainerCpuMetrics` 注册：

- `process_container_cpu_usage_seconds`：容器 CPU 累计用量（秒，单调计数器）；
- `process_container_cpu_quota_cores`：配额核数（无配额 NaN）；
- `process_container_cpu_periods`：CFS 周期累计数；
- `process_container_cpu_throttled_periods`：被节流周期累计数；
- `process_container_cpu_throttled_seconds`：节流累计时间（秒）。

与容器内存指标一致，注册器强引用 reader，避免 Micrometer 弱引用导致 GC 后读数为 NaN。

### 3. 告警规则

`ops-monitoring/rules/lab-rules.yml`：

- `ServiceCpuHigh`：`max by (service) (100 * rate(process_container_cpu_usage_seconds[1m]) / process_container_cpu_quota_cores) > 80`，`for: 20s`，labels：`rule=container_cpu`、`metric=container_cpu_saturation_percent`、`scale=1`、`threshold=80`。无配额时 quota 为 NaN，结果为 NaN，不触发。
- 新增 `ServiceCpuThrottled`：`max by (service) (100 * rate(process_container_cpu_throttled_periods[1m]) / rate(process_container_cpu_periods[1m])) > 50`，`for: 20s`，labels：`rule=container_cpu_throttle`、`metric=container_cpu_throttled_ratio_percent`、`threshold=50`。
- 控制组（无注入 L3 c1）应 0 告警；注入 product-service 70%（配额 0.7 核）时饱和率接近 100%、节流占比应显著大于 50%。

### 4. 服务状态证据字段

`Query.QueryRequest` 增加可选 `rateWindow`（如 `1m`）：非空时 Prometheus 适配器把选择器包装成 `rate(选择器[窗口])`，由 Prometheus 按原始抓取样本计算速率；该字段仅内部适配器使用，不暴露给 Agent 工具入口。原因：Prometheus 抓取间隔 5s，而 `query_range` 步长按 `(end-start)/100` 取整（300s 窗口为 2s），区间结果会按步长重复阶梯值；直接对相邻返回点差分会把 5s 增量压进 2s 间隔。实测 0.7 核注入被放大到 1.75 核 / 饱和率 250.59%，改用 `rate()[1m]` 后峰值 0.6995 核 / 饱和率 99.93%，与告警规则语义一致。

`Query.ServiceState` 加法式新增可空字段（保留既有 12 参/6 参构造兼容）：

- `containerCpuUsagePeakCores`：窗口内 `rate(process_container_cpu_usage_seconds[1m])` 的最大值（核）；
- `containerCpuQuotaCores`：窗口内最小正配额（注入限流后复位为常规配额时，末值会冲淡注入期间饱和率；取最小正值使证据与告警一致）；
- `containerCpuSaturationPeakPercent`：用量峰值 / 配额 × 100，无配额或分母 ≤ 0 为 null；
- `containerCpuPeerMedianPeakCores`：窗口内其他受管服务 `rate()[1m]` 峰值的中位数；
- `containerCpuRelativeRatio`：目标峰值 / 其他服务中位数（分母 ≤ 0 为 null）；
- `containerCpuThrottledRatioPercent`：窗口内节流周期增量 / 周期增量 × 100，无增量或非正为 null。

`DockerServiceStateConnectorAdapter` 为每个缺失指标写入 provenance `partialReason`（含「容器 CPU」），不填 0；JVM 字段保持原语义。`describeQuery` 说明容器 CPU 主判据与 JVM 辅助。

### 5. 提示词与工具摘要

- `tools.py` 的 `_summarize_service_states` 输出 6 个新字段，缺失显示为 null/未获取。
- `context.py` 的 `SYSTEM_PROMPT` 明确：CPU 主判据是容器级 CPU（饱和率峰值、用量峰值、配额、节流占比、跨服务中位数/相对倍数）；JVM `process_cpu_usage` 相关字段只作辅助，不得作为主判据或据此排除 CPU；缺失字段写入 `not_obtained`；并提示可用 `query_metrics` 查询容器 CPU 指标。

### 6. 采集与兼容

- `collect.sh` 的 `METRIC_QUERIES` 加入 5 个容器 CPU 指标；旧样本无这些序列按缺失处理，不回溯补造。
- 数据库无 schema 变更；旧前端/旧 API 调用不受影响。
- `cascade-fault-lab`、`ops-monitoring` 不在 `agentops` git 仓库内，改动清单在 `VERIFICATION.md` 记录。

## Risks / Trade-offs

- 容器首次抓取后 `rate()` 需要至少两个采样点：刚启动或窗口过短时饱和率/节流占比可能为 null，提示词要求写入未获取而非判正常。
- `quota` 为 NaN 的序列在 PromQL 除法中整体为 NaN，属于预期行为；若未来需要告警「无限配额但使用异常」，需另设规则，不在本变更范围。
- 旧样本与未重建镜像的服务没有容器 CPU 序列：`service.state` 会返回 null 并标 partial，Agent 需回退到辅助证据。
- 本地 Prometheus 规则改动需要重载/重启后生效；服务器无需新增容器。
- `rate()[1m]` 与告警规则同窗口：对短于 1 分钟的瞬时尖峰有平滑，可能低估瞬时峰值；以与告警判定口径一致优先于瞬时精度。
