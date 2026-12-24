# Verification: 事故去重时间窗与告警证据范围收口

## 1. OpenSpec 校验

- `openspec validate alert-dedupe-evidence-scope --strict` 通过。

## 2. 单元/集成测试（先测后改）

- RED：新增测试最初因 `ProjectConfig.alertDedupeWindowSeconds` 未实现而编译失败（预期失败）。
- GREEN：Java 全量 `mvn -q test` **395 tests，0 failures，0 errors**（临时停 `ops-loki`，跑完恢复）。
- 新增/更新用例：
  - `AlertIngestionServiceTest.sameServiceAlertOutsideDedupeWindowCreatesNewIncident`：窗口外同服务告警新建事故。
  - `AlertDedupeConcurrencyTest.concurrentSameServiceAlertsCreateSingleIncident`：两线程同时提交同服务不同告警名，只建一条事故、两条告警。
  - `AlertHistoryConnectorAdapterTest.executeFiltersToRequestIncidentWhenProvided`：携带 `incidentId` 时只返回本事故告警。
  - `ProjectConfigTest.readsAlertDedupeWindowWithDefault`：默认 120 秒、可覆盖为 45 秒。

## 3. 真实产物核对

- 重启 8088（新 jar，pid 27156），`GET /api/health` 返回 `status=UP, dbConfigured=true`。
- 真实调用 `POST /api/agent/tools/query_alerts`（`X-Incident-Id: 9018`，service=gateway-service）：
  - 返回 `alert-9136, alert-9137, alert-9138`，标签 `incidentId=9018`；
  - 不再包含属于 9017 的 `alert-9135`。
- 真实并发 webhook：对服务 `dedupe-live-test` 并发提交 `DedupeLiveCPU` 与 `DedupeLiveMem` 两条 firing 告警：
  - 两次响应均为 `incidentId=9019`（`alertCount=2, merged=true` 与 `alertCount=1, merged=false`）；
  - 数据库核对该事故仅 1 条、告警 2 条；
  - 测试数据（notification / alert / incident）已清理，remaining=0。

## 4. 说明

- 并发互斥为控制面单实例内的按 `orgId + service` 锁 + 锁内事务提交（TransactionTemplate），不涉及数据库表结构变更。
- 告警历史过滤在适配器层按 `request.incidentId()` 过滤，未传事故上下文时保持原有行为。
