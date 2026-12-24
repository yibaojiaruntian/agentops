# Verification: 告警恢复收口语义修正

日期：2026-12-24

## 变更内容

- `AlertService.handleResolved`：全部告警恢复时只写事故 `resolved_at`，不再把事故状态改为 `COMPLETED`。
- `AlertService.ingest`：`resolved` 告警找不到活动事故时，依次回退到最近同指纹事故、最近同服务且含同指纹 firing 告警的事故；仍找不到则不建事故、不落告警、不发通知、不取证，返回 `AlertIngestView(null, null, 0, false)`。
- `IncidentMapper` / `IncidentMapper.xml`：新增 `selectLatestByFingerprint`、`selectLatestByServiceName`（不限状态与 `resolved_at`）。
- 测试：`AlertIngestionServiceTest` 新增/收紧 6 个用例；`AlertServiceCaptureTriggerTest` 收紧孤立 resolved 断言。
- 历史数据修复：将事故 9016 的告警 9134 归回 9015，把 9015 下同指纹 firing 告警 9131 标记恢复，删除幽灵事故 9016。

## 测试（先 RED 后 GREEN）

### RED

`mvn -q test "-Dtest=AlertIngestionServiceTest,AlertServiceCaptureTriggerTest"`：29 tests，7 failures：

- `resolvedAlertMarksIncidentResolved` 期望状态 NEW，实得 COMPLETED；
- `resolvedAlertKeepsInvestigatingStatusAndAllowsCompletion` 期望 INVESTIGATING，实得 COMPLETED；
- `resolvedAlertForMergedAlertAttachesToCompletedIncident` 期望事故数 1，实得 2（新建 9016 式幽灵事故）；
- `resolvedAlertForOriginalFingerprintAttachesToCompletedIncident` 告警数期望 2，实得 3；
- `resolvedAlertWithNoMatchingHistoricalAlertIsIgnored` 期望 `incidentId=null`，实得新事故 id；
- `resolvedAlertWithoutExistingIncidentIsIdempotentlyIgnored` 期望 `incidentId=null`，实得新事故 id；
- `resolvedAlertDoesNotTriggerCapture` 期望 `incidentId=null`，实得 101。

### GREEN（定向 → 全量）

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| Java 定向 | `mvn -q test "-Dtest=AlertIngestionServiceTest,AlertServiceCaptureTriggerTest"` | 29 passed（exit 0） |
| Java 全量 | 临时停 `ops-loki` 后 `mvn -q test` | 391 tests，0 failures（`MVN_EXIT=0`），随后恢复 `ops-loki` |
| OpenSpec | `openspec validate --all --strict` | 通过（归档后 20 passed） |

前端本次未改动，未运行前端门禁；Python 指标摘要改动见 `agent-metric-summary` 变更。

## 真实运行验证（不调用大模型 / 权限内真实诊断）

### 1. 重建重启后 webhook 探测

- 8088 新 jar（19:12:15 构建）重启后 `/api/health` 返回 UP，8000/5173 在线。
- 真实 webhook 提交孤立 resolved `ProbeResolvedOnly`（probe-service）与重复 resolved `ServiceP95LatencyHigh`（gateway-service）：
  - 返回 `{"code":0,"message":"ok","data":{"alertCount":0,"merged":false}}`（`incidentId/incident` 为 null 未序列化）；
  - 事故数 12 → 12、告警数 27 → 27，无新增事故/告警/通知/取证。

### 2. 真实故障注入 E2E（同时验证修复）

- 19:15:05 在服务器执行 `chaos/net_delay_inject.sh gateway-service 400`（实验 `EXP-20261224-191505-net_delay`）。
- 服务器启动 `scripts/load.sh L2 120 6` 压测网关（19:15:06 ~ 19:17:06，load average 0.87）。
- 本地 Prometheus 规则 `ServiceP95LatencyHigh` 与 `ServiceAvgLatencyHigh` 均于 19:15:37 进入 firing；本地 Alertmanager 19:15:47 推送 webhook：
  - 新建事故 9017（ServiceP95LatencyHigh / gateway-service / NEW）与 9018（ServiceAvgLatencyHigh / gateway-service / NEW）；两条告警并发到达时同服务合并出现竞态（见已知问题）。
- 自动取证：`RemoteCaptureService` 触发 SSH 取证，样本目录 `server-data-live/incident_20261224_191507` 于 19:16:53 完成。
- 19:18:57 规则恢复后 Alertmanager 推送 resolved（先于手动恢复）：
  - 事故 9018 的所有告警均标记 resolved；9018 状态保持 `NEW`、记录 `resolved_at=2026-12-24 19:18:57`，事故总数 14（未新建幽灵事故）；
  - 之后 19:25:18 再次提交 `ServiceP95LatencyHigh` resolved，收口到已终态事故 9017：返回 `merged=true, incidentId=9017, alertCount=2`，9017 下告警 9135 标记 resolved，事故总数保持 14。
- 19:19:06 执行 `chaos/recover.sh EXP-20261224-191505-net_delay` 恢复网关 netem。
- 真实诊断（预算 ≤0.08 元/次）：
  - 第 1 次：事故 9017（task 13 / report 9208）→ `abstain/weak`，原因“达到最大工具调用轮数（5 轮），未能得出结论”，cost `0.020204` 元。原因是 `query_metrics` 摘要只取前 5 条全零序列，关键高延迟序列未进入上下文（由 `agent-metric-summary` 修复）。
  - 第 2 次：事故 9018（task 14 / report 9209）→ `likely/moderate`，`root_cause_service=gateway-service`、`fault_type=network`，cost `0.022203` 元，`durationMs=22039`，13 条步骤、23 条证据（报告含 7 证据 / 5 排除 / 3 未获取），摘要 441 字符。
  - 两次合计 `0.042407` 元。
- 浏览器实检（内置浏览器，临时账号已删除）：打开 `http://localhost:5173/incidents/9018`，页面渲染“已完成 / 当前摘要 / Risk 根因 gateway-service 网络 / 诊断结论 likely moderate / 证据 20 排除 5 未获取 6 / 调查步骤 13 步”，无 console 错误；截图见 `D:/graduation thesis/e2e_evidence_20261224/`（01 概览、02 诊断结论、03 步骤时间线）。

## 已知问题

- 同服务不同告警并发到达（Alertmanager 按 alertname+service 分组同时 POST）时，`AlertService.ingest` 的“查活动事故→建事故”存在竞态，本次 E2E 因此生成 9017/9018 两条同源事故；未在本次变更内修复，留作后续（考虑按组织对 ingest 事务串行化或唯一约束）。
- 诊断完成 `INVESTIGATING→COMPLETED` 时会刷新 `resolved_at` 为完成时刻，告警恢复时间可能被覆盖（本次 9018：19:18:57 → 19:21:31）；属既有状态机语义，未改动。
