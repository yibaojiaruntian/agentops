# Proposal: 故障证据可观测性与 2 核 4G 实验设计约束

## Why

2026-12-24 的 6 次实时验证暴露的问题不是模型或提示词，而是证据链上看不到故障类型：

- **CPU 类型 0/2**：注入受容器配额限制，实测 `process_cpu_usage` 峰值约 0.55，低于 `ServiceCpuHigh` 的 0.85 阈值；`get_service_state` 未绑定事故时间窗（`timeRangeSource=default`）且只取查询当刻最后一个点，Agent 据此认定「资源无异常」并排除 CPU；规则基线靠跨服务相对 CPU 基线能 2/2 命中。
- **memory 类型 0/2**：Prometheus 只采集 JVM/进程指标，看不到容器 tmpfs（`/dev/shm`）60MB 占用；本地告警规则没有内存项；且取证时 `docker stats` 是实时采集，排队后采集时间可能已晚于故障恢复。
- **实验设计**：压测脚本在 2 核数据面服务器内运行，L3 负载本身即可把控制组 p95 推到告警阈值，故障症状与负载放大不可分；6 次验证只有 1 条级联样本，且故障专属信号与样本配额没有成文约束。

## What Changes

- **容器内存/tmpfs 指标进入可观测链路**：实验床公共库为 6 个 Java 服务增加 cgroup 内存 / shmem / 上限的 Micrometer 指标，由既有 Prometheus 抓取（不新增数据面容器）；采集脚本把新指标写入 `metrics.csv`。
- **本地告警规则补齐故障专属项**：新增基于容器 shmem 的 `ServiceMemoryHigh` 规则；`ServiceCpuHigh` 阈值按同负载无故障控制组校准；规则与实验设计文档阈值同步。
- **`get_service_state` 返回窗口峰值与相对基线**：`service.state` 纳入事故时间窗注入；适配器在窗口内计算 CPU 峰值、其他服务峰值中位数/相对倍数，以及容器内存/shmem 峰值与上限；缺失指标返回 null 并标注未获取，不填 0。
- **Agent 摘要与提示词采用新判据**：`get_service_state` 摘要展示新字段；系统提示词要求用窗口峰值/相对基线判断 CPU、用容器内存/shmem 判断 memory，缺失项写入 `not_obtained`，不得仅凭绝对阈值或查询当刻状态排除。
- **2 核 4G 实验设计约束**：压测端移出数据面服务器；每类故障先跑无故障控制组校准阈值；定义故障专属信号映射表；按 CPU/memory/network 各自的简单与级联样本设计矩阵，样本不足 3 个标注初证。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `datasource-query`：服务状态查询绑定事故时间窗，新增窗口峰值、跨服务 CPU 相对基线与容器内存/shmem 证据字段。
- `diagnosis-orchestration`：工具网关时间窗注入范围加入 `service.state`。
- `agent-tool-loop`：提示词与服务状态摘要采用窗口峰值、相对基线与容器内存判据。
- `evaluation-framework`：新增实验故障专属信号与阈值校准、压测端外置与控制组基线、级联样本与样本配额设计约束。
