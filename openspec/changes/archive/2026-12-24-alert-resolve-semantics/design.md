# Design: 告警恢复收口语义修正

## Context

- `IncidentMapper.xml` 的 `selectByFingerprint` / `selectByServiceName` 都带 `resolved_at IS NULL AND status NOT IN ('COMPLETED','FAILED')`，只返回活动事故。
- `IncidentStateMachine` 只允许 `INVESTIGATING→COMPLETED/FAILED`，`AlertService.handleResolved` 直接写 `COMPLETED` 绕过了状态机。
- 事故 9015 在 18:42:11 因诊断完成置 `COMPLETED` 并写 `resolved_at`；18:42:43 合并进来的 `ServiceP95LatencyHigh` 的 resolved 通知到达，活动事故查询为空，于是创建了 9016（仅含一条 resolved 告警，无诊断任务/报告）。

## Goals / Non-Goals

**Goals:**

- 告警恢复不改变事故诊断状态，只记录 `resolved_at`。
- `resolved` 告警绝不新建事故；已合并进历史事故的告警恢复仍能收口。

**Non-Goals:**

- 不改变 `firing` 新建事故、指纹去重、同服务合并与触发取证的语义。
- 不调整前端状态文案与诊断按钮逻辑（前端按 `NEW/TRIAGED` 显示「开始诊断」已符合新语义）。
- 不处理优先级 2/3 的 Agent 收敛改进。

## Decisions

### 1. 恢复收口回退链：活动事故 → 最近同指纹 → 最近同服务（需含同指纹 firing 告警）

解析顺序：

1. 活动同指纹事故（现有）；
2. 活动同服务事故（现有）；
3. 仅对 `resolved`：`selectLatestByFingerprint` 不限状态与 `resolved_at`，命中即收口；
4. 否则 `selectLatestByServiceName` 取最近同服务事故，校验其告警列表中存在「同指纹且仍为 firing」的告警才收口；
5. 仍无相关事故：幂等受理，返回 `AlertIngestView(null, null, 0, false)`，不落告警库、不发通知、不触发取证。

备选（否决）：直接把 resolved 告警落库成无事故记录——`alert.incident_id` 为 NOT NULL 外键，且规格要求告警查询按事故聚合；备选（否决）：无活动事故时直接丢弃不返回——Alertmanager 需要稳定 2xx 受理语义，空受理视图即是幂等应对。

### 2. 收口时仍标记同指纹历史 firing 告警恢复

沿用 `markPriorFiringResolved`：把收口事故下同指纹的 firing 告警标记为 resolved，然后执行 `handleResolved`。若该事故还有其它 firing 告警，只追加记录与标记同指纹告警，不改事故状态；若全部恢复且 `resolved_at` 为空，只写 `resolved_at`。

### 3. 状态不变更

`handleResolved` 删除到 `COMPLETED` 的跳转，仅以当前状态调用 `updateStatus(id, currentStatus, now, now)` 写入 `resolved_at`。

### 4. 历史数据修复

对 9016：把告警 9134 的 `incident_id` 指向 9015，标记 9015 下同指纹 firing 告警恢复，删除事故 9016。修复仅针对本机运行库，不写入通用迁移（避免误删其它环境历史数据）。
