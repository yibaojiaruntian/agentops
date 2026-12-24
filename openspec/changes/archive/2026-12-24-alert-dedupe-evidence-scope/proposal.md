# Proposal: 事故去重时间窗与告警证据范围收口

## Why

真实故障注入 E2E 暴露两处重复/越界问题：

- 同一次故障让 gateway-service 的 `ServiceP95LatencyHigh` 与 `ServiceAvgLatencyHigh` 两条规则几乎同时触发，Alertmanager 并发 webhook 各自查不到活动事故，于是新建了 9017 与 9018 两条同源事故；同一服务后续到达的合并告警也缺少时间窗约束，可能把很久之后的新告警并入陈旧活动事故。
- 事故 9018 的诊断报告引用了 `alert-9135~9138`，其中 9135 属于 9017；告警历史连接器按「组织 + 时间窗」返回了窗口内所有事故的告警，没有按当前事故收口。

## What Changes

- **同服务合并加时间窗并做并发互斥**：新增 `alert.dedupeWindowSeconds`（默认 120 秒）。告警接入按 `orgId + service` 加锁，并在事务提交后才释放锁；同指纹活动事故优先合并，其次仅合并事故开始时间与告警开始时间相差不超过窗口的同服务活动事故；窗口外的新告警新建事故。
- **告警历史查询按事故收口**：`AlertHistoryConnectorAdapter` 在请求携带 `incidentId` 时只返回该事故的告警记录，诊断工具 `query_alerts` 不再暴露其他事故的 `alert-<id>`。
- **测试与规格同步**：补充并发接入、窗口内/外合并、可配置窗口、告警按事故过滤等测试；更新 `alert-ingestion` 与 `incident-forensics` 规格。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `alert-ingestion`：修改「同服务多指标告警合并」并要求时间窗与并发安全；新增「告警历史查询按事故过滤」。
- `incident-forensics`：新增「证据告警引用限于本事故」。
