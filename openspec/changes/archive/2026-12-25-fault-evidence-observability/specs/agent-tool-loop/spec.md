# agent-tool-loop Specification (delta)

## ADDED Requirements

### Requirement: 资源故障判据使用窗口峰值与相对基线
诊断提示词与 `get_service_state` 摘要 SHALL 采用窗口峰值与相对基线作为 CPU/内存类故障判据：系统提示词 MUST 要求模型对照事故窗口内目标服务 CPU 峰值与其他服务峰值中位数/相对倍数，并检查容器内存与 tmpfs/shmem 峰值，不得仅因绝对 CPU 使用率未超阈值、查询当刻状态正常或 JVM 内存/GC 正常就排除 `cpu` / `memory`；工具摘要 MUST 展示 `cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio`、`containerMemoryPeakMb`、`containerShmemPeakMb`、`containerMemoryLimitMb` 字段；缺失字段 MUST 引导模型写入 `not_obtained`，MUST NOT 作为资源正常的排除依据。

#### Scenario: 提示词包含相对基线与容器内存判据
- **WHEN** 构造初始 messages
- **THEN** system 提示词包含按窗口峰值与跨服务相对基线判断 CPU、按容器内存/shmem 判断 memory、以及缺失字段写入 `not_obtained` 的明确指引

#### Scenario: 服务状态摘要保留新增证据字段
- **WHEN** 网关返回含 `cpuWindowPeakPercent=55.0`、`cpuRelativeRatio=2.75`、`containerShmemPeakMb=60.0` 的服务状态
- **THEN** 工具观察摘要包含这些字段及其数值，不只保留 `cpuPercent` 与 `memoryMb`
