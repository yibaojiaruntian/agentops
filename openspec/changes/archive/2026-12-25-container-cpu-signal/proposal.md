# Proposal: 容器级 CPU 主判据（container-cpu-signal）

## Why

现有 CPU 告警与证据以 JVM `process_cpu_usage` 为主判据，在 2 核 4G 实验床上存在结构性缺陷：

- 注入收紧容器配额（如 `--cpus 0.7`）后，JVM `process_cpu_usage` 峰值受配额压制在 0.5~0.7 附近，绝对阈值需要随配额反复校准，且与真实「顶到配额」之间没有直接对应。
- 正常容器默认无 CPU 配额（`NanoCpus=0`），仅靠绝对使用率或跨服务 JVM 相对倍数，难以区分「配额耗尽」与「正常负载抬升」。
- 容器已通过 cgroup 暴露与 JVM 无关的 CPU 事实：累计 CPU 用量、配额核数、CFS 周期与节流周期。它们可直接回答「容器是否达到配额」与「是否被内核节流」。

## What Changes

- **实验床容器级 CPU 指标**：`common-lib` 新增 cgroup v2/v1 CPU 读取器与 5 个 Micrometer Gauge（容器 CPU 累计用量、配额核数、CFS 周期、节流周期、节流时间），由既有 Prometheus 抓取，不新增数据面容器。
- **告警规则切换**：`ServiceCpuHigh` 改为容器 CPU 饱和率（`100 * rate(usage) / quota > 80`）；新增 `ServiceCpuThrottled`（CFS 节流周期占比 `> 50%`）；无配额容器以 NaN 表达，不误报。
- **服务状态证据**：`service.state` 新增 6 个容器 CPU 字段（用量峰值核数、配额核数、饱和率峰值、其他受管服务峰值中位数、相对倍数、节流周期占比）；保留 JVM `process_cpu_usage` 相关字段为辅助证据。
- **诊断判据切换**：系统提示词与 `get_service_state` 摘要以容器级 CPU 为主判据，JVM 进程指标仅作辅助，不得作为 CPU 主判据或据此排除 `cpu`。
- **采集与离线可见性**：`scripts/collect.sh` 将 5 个容器 CPU 指标写入事件窗口 `metrics.csv`。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `datasource-query`：服务状态查询新增容器级 CPU 证据与缺失/无配额语义。
- `agent-tool-loop`：提示词与 `get_service_state` 摘要采用容器级 CPU 作为 CPU 故障主判据。
