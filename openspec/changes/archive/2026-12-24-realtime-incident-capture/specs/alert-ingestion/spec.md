# alert-ingestion Specification (delta)

## ADDED Requirements

### Requirement: 告警时间归一化
系统 SHALL 将告警负载中带时区偏移的开始时间（如 Alertmanager 的 UTC `startsAt`）按服务器本地时区归一化后写入事故与告警记录；事故开始时间 MUST 表示本地时间，与取证样本目录名、样本事件窗口使用同一时间基准。

#### Scenario: UTC 告警时间转本地时间
- **WHEN** 收到 `startsAt` 为 `2026-12-22T00:57:07.488Z` 的 firing 告警且服务器时区为东八区
- **THEN** 新建事故的 `started_at` 为本地时间 `2026-12-22 08:57:07`，不保留 UTC 时刻

#### Scenario: 带本地偏移的时间保持本地时间
- **WHEN** 收到 `startsAt` 为 `2026-12-22T08:57:07+08:00` 的告警且服务器时区为东八区
- **THEN** 新建事故的 `started_at` 为 `2026-12-22 08:57:07`

### Requirement: 新事故自动取证
系统 SHALL 在告警触发新建事故（首条 firing 告警）后，按事故事件窗口异步执行数据面取证：经只读 SSH 在数据面运行 `scripts/capture_window.sh` 抓取事件窗口指标、容器资源与调用链，并将结果目录拉回控制面样本根。同指纹重复告警、同服务合并告警与 resolved 告警 MUST NOT 触发取证；取证关闭时 MUST NOT 执行任何远程命令；取证失败 MUST 只记录日志、不阻断告警入库与事故创建。

#### Scenario: 新事故触发取证
- **WHEN** 收到一条新建事故的 firing 告警且取证已开启
- **THEN** 异步触发一次取证，样本目录名形如 `incident_<事件起点>`，事件窗口覆盖事故开始时间前余量到当前时刻后余量

#### Scenario: 合并告警不重复取证
- **WHEN** 同指纹或同服务的活动事故再次收到 firing 告警
- **THEN** 不触发取证

#### Scenario: 取证失败不阻断告警入库
- **WHEN** 取证 SSH 命令失败或超时
- **THEN** 告警与事故仍正常入库，失败原因记录日志

#### Scenario: 取证关闭时不执行远程命令
- **WHEN** `capture.enabled` 为 false 且收到新事故 firing 告警
- **THEN** 不执行任何 SSH/scp 命令，告警正常入库
