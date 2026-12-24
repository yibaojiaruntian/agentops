# Proposal: 告警恢复收口语义修正（不建幽灵事故、不篡改诊断状态）

## Why

真实事故 9016 在页面上显示「已完成」，但摘要、诊断结论与步骤全部为空，且无法再发起诊断。核对数据库与代码后确认是两个告警恢复处理缺陷叠加：

- `AlertService.handleResolved` 在某事故下全部告警恢复后，绕过状态机把 `NEW/TRIAGED/INVESTIGATING` 事故直接改为 `COMPLETED`。前端把 `COMPLETED` 渲染成「已完成」，但从未生成诊断任务与报告；事故进入终态后 `canDiagnose` 也不再显示「开始诊断」。
- `AlertService.ingest` 处理 `resolved` 告警时，若按指纹与按服务的「活动事故」查询都找不到事故，会走 `createOrReuse` 新建事故。当原 firing 告警已合并进一个已完成为终态的父事故（9015）时，恢复通知必然生成只有一条 resolved 告警的幽灵事故（9016）。

## What Changes

- **恢复只记录恢复时间**：`handleResolved` 只写入事故 `resolved_at`，不再修改事故状态；事故状态仅由状态机流转或诊断完成回调置为 `COMPLETED/FAILED`。
- **resolved 告警不新建幽灵事故**：活动事故查询为空时，按「最近同指纹事故」→「最近同服务且含同指纹 firing 告警的事故」收口到已有事故；仍找不到相关事故时视为幂等受理，返回 `incidentId=null`、`incident=null`、`alertCount=0`，不写告警记录、不发通知、不触发取证。
- **补充 Mapper 查询**：`IncidentMapper` 新增不限状态/恢复时间的 `selectLatestByFingerprint` 与 `selectLatestByServiceName`，仅用于恢复收口。
- **测试与规格同步**：更新 `AlertIngestionServiceTest` 与 `AlertServiceCaptureTriggerTest`，更新 `alert-ingestion` 与 `incident-lifecycle` 规格。
- **历史幽灵事故清理**：本机控制台数据库中事故 9016（无诊断任务与报告的 COMPLETED 事故）做数据修复，把其 resolved 告警收回 9015 并删除幽灵事故。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `alert-ingestion`：修改「告警恢复处理」；新增「恢复告警不新建幽灵事故」与「孤立恢复告警幂等受理」要求。
- `incident-lifecycle`：新增「告警恢复不改变事故诊断状态」要求。
