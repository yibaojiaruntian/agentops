# Design: 故障证据可观测性与 2 核 4G 实验设计约束

## Context

- 实时验证（`eval_results/live_verify_20261224/REPORT.md`）6 个样本：CPU 2/2、memory 2/2 的故障类型为空或弃权，仅 2 个 net_delay 样例命中 schema 级 `network`。
- 实测证据：
  - CPU 样本窗口内 `process_cpu_usage` 峰值：目标 product-service 0.552 / 0.531，其他服务最高 0.226 / 0.208；`ServiceCpuHigh` 阈值 0.85 不会触发，告警实际由延迟规则产生。
  - memory 样本 `docker_stats.csv` 在取证时刻已恢复（注入 21:32:49–21:34:50，容器资源采集 21:37:14–21:37:45），容器内存峰值 281.7MB 与基线无差；JVM 内存/GC 均正常，tmpfs 60MB 在 JVM 指标中不可见。
  - 本地 Prometheus 只抓取 6 个服务的 `/actuator/prometheus`；服务器 Prometheus compose 内存预算已用 3464/3488 MiB，不能再加常驻容器。
  - `AgentToolController.TIME_CAPABILITIES` 仅含 `metrics.query`、`logs.search`、`trace.query`、`alerts.query`，`service.state` 被显式排除；`DockerServiceStateConnectorAdapter` 只查 `up` / `process_cpu_usage` / `jvm_memory_used_bytes` 的末值。
  - 本地告警规则 `ops-monitoring/rules/lab-rules.yml` 只有 `ServiceP95LatencyHigh`、`ServiceAvgLatencyHigh`、`ServiceCpuHigh`。
  - 压测脚本 `load.sh` 在服务器本机执行，与故障注入争抢 2 核 CPU；L3 高并发控制组 p95 可达 405ms，已经超过 200ms 告警阈值。
  - 6 个实时样本仅 1 条级联（NET-2：告警 gateway-service，根因 product-service）。
- 实验床 `cascade-fault-lab` 非 git 仓库；本地控制面仓库为 `agentops`（本 change 归档提交处）；告警规则在 `ops-monitoring`；实验设计文档放工作区 `docs/`。

## Goals / Non-Goals

**Goals:**

- 让 CPU、memory 两类故障在事故时间窗内有可辨识、可追溯到具体指标的专属证据，且历史窗口可回查（不依赖取证当刻）。
- 告警来源从「仅延迟放大」扩展到故障专属规则，且阈值由控制组实测校准。
- 在 2 核 4G 约束下给出可复现的实验设计：压测端外置、控制组基线、简单/级联样本矩阵与配额口径。

**Non-Goals:**

- 不扩展输出契约的故障类型枚举（`net_delay` / `net_loss` 仍归 `network`，子类型契约留待单独变更）。
- 不新增数据面容器、不升级 4 核 8G、不突破 compose 3.4GB 内存上限。
- 不引入多根因/多故障并发注入；不改历史样本 `label.json`；不给旧样本补造新指标。
- 不修改规则基线/单轮 LLM 的判定逻辑（新指标进入 `metrics.csv` 后离线上下文自动可见，规则逻辑调整另议）。

## Decisions

### 1. 容器内存指标由服务自身暴露（无新增容器）

在 `common-lib` 增加 Micrometer Gauge 注册器，从容器内 cgroup 文件读取：
- `process_container_memory_used_bytes` ← `/sys/fs/cgroup/memory.current`（回退 v1 `memory/memory.usage_in_bytes`）；
- `process_container_memory_shmem_bytes` ← `memory.stat` 的 `shmem` 字段（回退 v1 `memory/memory.stat`）；
- `process_container_memory_limit_bytes` ← `memory.max`（回退 v1 `memory.limit_in_bytes`）。

Gauge 在 Prometheus 抓取时读取，仅文件可读时注册；读取失败不注册或返回 NaN，不以 0 冒充正常。服务内存增量仅为几个 Meter，不改变 compose 配额。服务器重建 6 个服务镜像并滚动重启使指标生效（`common-lib` 被各服务依赖）。

### 2. 本地告警规则扩展与阈值校准

`ops-monitoring/rules/lab-rules.yml`：
- 新增 `ServiceMemoryHigh`：`max by (service) (process_container_memory_shmem_bytes) > 33554432`（32 MiB，控制组基线应接近 0，60MB tmpfs 注入稳定触发），`for: 20s`，labels：`rule=container_memory`、`metric=container_shmem_mb`、`scale=0.0000009536743164`（字节→MB）、`threshold=32`。
- `ServiceCpuHigh` 保留规则名与 `rule=process_cpu` 标签，阈值由控制组校准后下调：阈值必须高于同负载控制组各服务 `process_cpu_usage` 峰值，且低于注入组目标服务峰值（例如控制组峰值 < 0.25、注入组 0.53~0.55 时取 0.35，实际数值以控制组实测为准）。阈值与两侧实测值记录到实验设计文档。
- 规则文件与文档阈值同步；本地 Prometheus 使用 `remote_read` 读取服务器 TSDB，新指标无需改隧道或方向。若仍保留旧 `ops-console` 自研轮询阈值配置，同步修改。

### 3. `service.state` 绑定事故时间窗并扩展证据字段

- `AgentToolController.TIME_CAPABILITIES` 加入 `CAP_SERVICE_STATE`；事故时间窗注入规则复用既有 `resolveTimeWindow`，溯源自然标记 `timeRangeSource=incident`。
- `Query.ServiceState` 加法式新增可空字段（保留 6 参构造兼容）：
  - `cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio`
  - `containerMemoryPeakMb`、`containerShmemPeakMb`、`containerMemoryLimitMb`
- `DockerServiceStateConnectorAdapter`：
  - `docker inspect` 继续提供 status/restarts/OOM，并取 `HostConfig.Memory` 作为 `containerMemoryLimitMb`（0 或缺失为 null）。
  - 窗口内查询 `process_cpu_usage`（无服务过滤取全部服务序列），按 `service` 标签计算各服务窗口峰值；目标服务峰值存 `cpuWindowPeakPercent`（×100），其余服务峰值中位数存 `cpuPeerMedianPeakPercent`（×100），`cpuRelativeRatio` = 目标峰值 / 其他服务峰值中位数（分母 ≤ 0 或不足两个服务时为 null，不除零、不强造基线）。
  - 窗口内查询 `process_container_memory_used_bytes` 与 `process_container_memory_shmem_bytes`，取最大值为 `containerMemoryPeakMb` / `containerShmemPeakMb`；序列缺失或 Prometheus 报错时字段为 null，并在 provenance `partial=true` / `partialReason` 说明「容器内存指标未获取」。
  - 既有 `cpuPercent` / `memoryMb` 保持原语义（兼容旧调用与 UI），新增字段只在能取到时输出。

### 4. Python 工具摘要与提示词判据

- `tools.py` 的 `_summarize_service_states` 保留原有字段，并输出新增字段（为 null 时标注未获取）。
- `context.py` 的 `SYSTEM_PROMPT` 增加资源判据：CPU 用窗口峰值 + 其他服务峰值中位数/相对倍数判断，不得仅因绝对使用率未超 0.85 或查询当刻状态正常就排除 `cpu`；memory 必须看容器内存/shmem 峰值，不得仅凭 JVM 堆/GC 正常排除；缺失字段写入 `not_obtained`，不能当作正常排除依据。

### 5. 采集与离线可见性

- `cascade-fault-lab/scripts/collect.sh` 的 `METRIC_QUERIES` 加入三个容器内存指标，事件窗口 `query_range` 自动写入 `metrics.csv`，`capture_window.sh` 无需额外改动即可获得历史窗口的容器内存。
- 旧样本无这些序列：离线读取器按缺失字段处理，不回溯补造；规则基线/单轮 LLM 逻辑不在本变更调整。
- `docker_stats.csv` 仍是实时采集，取证排队可能晚于故障恢复，实验文档必须写明该限制；内存证据以 Prometheus 窗口指标为准。

### 6. 2 核 4G 实验设计

新增工作区文档 `docs/06-2核4G实验设计.md` 与压测客户端 `cascade-fault-lab/scripts/load_client.py`（Python 标准库，可在 Windows 控制面运行，保持与 `load.sh` 相同的链路定义与汇总字段）：
- **压测端外置**：压测在本机控制面运行，`GATEWAY_BASE` 指向数据面网关（直连 8080 或 SSH 隧道），数据面主机不运行压测进程；记录压测端位置、访问方式、链路、并发、时长。
- **控制组先行**：每条链路/并发正式注入前跑无故障控制组（`label` 标 `control`，不提交诊断），要求 0 告警并记录各服务 p95、CPU 峰值、容器内存/shmem 峰值；阈值与控制组数据写入文档。
- **故障专属信号映射表**：cpu → `process_cpu_usage` 相对基线 + 校准后的 `ServiceCpuHigh`；memory → `process_container_memory_shmem_bytes` + `ServiceMemoryHigh`；network → gateway/上游自耗时与下游处理耗时对照（`get_trace`）+ 延迟告警。exception/slow_sql/disk/mq 等无专属告警的类型不进入实时验证，除非先补规则与断言。
- **简单/级联样本矩阵**：每类故障各设计简单（告警服务=根因）与级联（告警服务≠根因）样本；级联通过注入下游服务、选上游告警事故获得（如注入 product-service 后选 gateway-service 事故）；事后 `label.json` 同时写 `root_cause_service` 与 `alert_service`；任一「类型×关系」格 n<3 标注初证，不宣称能力达标。
- **预算**：实时诊断单次上限仍为 0.08 元，每轮验证前给出总预算上限并记录实际费用。

## Risks / Trade-offs

- 重建 6 个服务镜像在 2 核服务器上耗时且吃内存：按模块逐个构建或本地构建后传输；构建前确认无注入故障，构建后核对 compose 内存上限未变。
- 新规则可能带来更多告警（CPU 阈值下调后 L3 负载可能触发其他服务告警）：必须先用控制组校准，控制组出现告警时不得开始注入实验。
- 取证仍可能排队：容器内存证据依赖 Prometheus 历史窗口，`docker_stats.csv` 只能作辅助；报告需注明采集时刻。
- 旧样本不含新指标：新旧样本的字段可用性不同，跨批次对比时需说明缺失，不得把字段缺失当作正常。
- `ops-monitoring`、`cascade-fault-lab`、`docs/` 不在 `agentops` git 仓库内：OpenSpec 的归档提交只覆盖 `agentops`，其余目录改动在 `VERIFICATION.md` 记录文件清单与验证输出。
