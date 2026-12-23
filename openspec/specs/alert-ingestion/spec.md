# alert-ingestion Specification

## Purpose
定义 AgentOps 告警接入契约：外部告警如何被接收与解析、指纹如何生成与去重、告警如何合并进已有活动事故、恢复信号如何被处理，以及原始告警如何留存与查询，使告警洪流不会制造重复事故。

## Requirements

### Requirement: 告警 Webhook 接收
系统 SHALL 提供外部告警接收接口，接受 Alertmanager 风格的告警负载，至少包含告警名、服务名、状态（firing/resolved）与开始时间；接收成功 MUST 返回受理结果与关联的事故标识。

#### Scenario: 接收 firing 告警
- **WHEN** 提交一条状态为 firing 的告警
- **THEN** 返回受理成功与关联事故标识，事故状态为 NEW

#### Scenario: 缺少告警名的请求被拒绝
- **WHEN** 提交不包含告警名的负载
- **THEN** 返回参数校验错误，不创建任何事故或告警记录

### Requirement: 告警指纹生成
系统 SHALL 按「来源 + 告警名 + 服务名」生成告警指纹；相同来源、告警名与服务名组合 MUST 生成相同指纹，不同组合 MUST 生成不同指纹。

#### Scenario: 相同组合指纹一致
- **WHEN** 两次计算同一来源、告警名与服务名的指纹
- **THEN** 两次结果相同

#### Scenario: 不同服务名指纹不同
- **WHEN** 计算服务名不同的两个告警指纹
- **THEN** 两个指纹不相同

### Requirement: 重复告警去重合并
系统 SHALL 在同一指纹已存在活动（未恢复）事故时，将新告警追加到该事故的告警列表，MUST NOT 创建新事故；告警条数 MUST 随每次重复告警递增。

#### Scenario: 重复告警合并到同一事故
- **WHEN** 连续提交两条同指纹的 firing 告警
- **THEN** 两次返回同一事故标识，该事故下有两条原始告警记录

### Requirement: 同服务多指标告警合并
系统 SHALL 将同一服务下不同告警名的告警合并到同一活动事故，事故标题以首次告警为准，新告警以独立记录追加。

#### Scenario: 同服务不同告警名合并
- **WHEN** 提交同一服务下两个不同告警名的 firing 告警
- **THEN** 两者关联同一事故，事故标题保持首次告警标题，告警记录为两条

### Requirement: 告警恢复处理
系统 SHALL 将状态为 resolved 的告警标记为恢复并记录恢复时间；同指纹的历史未恢复告警 MUST 一并标记为恢复；当事故下全部告警均已恢复时，MUST 将事故标记为已恢复并记录恢复时间。

#### Scenario: 告警恢复
- **WHEN** 提交同指纹的 resolved 告警
- **THEN** 该告警记录状态为 resolved 并带恢复时间，同指纹的历史未恢复告警也一并标记为 resolved

#### Scenario: 全部告警恢复后事故标记恢复
- **WHEN** 某事故下唯一一条告警被提交 resolved
- **THEN** 该事故被标记为已恢复，恢复时间被记录

### Requirement: 原始告警留存与查询
系统 SHALL 留存每条接收到的原始告警负载与接收时间，并支持按事故标识查询其告警列表；查询不存在事故的告警时 MUST 返回空列表而非错误。

#### Scenario: 按事故查询告警
- **WHEN** 按事故标识查询告警列表
- **THEN** 返回该事故下的告警记录，含来源、告警名、状态与接收时间

#### Scenario: 查询不存在事故的告警
- **WHEN** 按不存在的事故标识查询告警列表
- **THEN** 返回空列表，不返回错误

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
