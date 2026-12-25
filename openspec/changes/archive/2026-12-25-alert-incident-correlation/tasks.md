# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `alert-ingestion`、`incident-lifecycle`、`diagnosis-orchestration`、`console-ui` 规格 delta

## 2. 数据模型与迁移

- [x] 2.1 `incident` 表新增 `incident_group`、`parent_incident_id` 与索引（`schema-h2.sql`、`infra/db/init.sql`）
- [x] 2.2 新增幂等 MySQL 迁移脚本 `infra/db/migrate-incident-correlation.sql` 并在本地库执行成功
- [x] 2.3 `Incident`、`IncidentMapper`（含 XML）与视图/DTO 同步两字段，新增 `selectAlertIncidentsBetween`、`selectByGroup`、`updateGroup`

## 3. 关联服务与接入（先测后改）

- [x] 3.1 单元测试 `IncidentCorrelationServiceTest`（7 场景）先红灯
- [x] 3.2 实现 `IncidentCorrelationService`：±5 分钟时间簇、静态拓扑双向可达、已有组并组、组键与根因选择、回写
- [x] 3.3 `AlertService` 新事故入库后接入关联，异常仅 warn 不影响入库；保留旧构造兼容
- [x] 3.4 集成测试 `AlertCorrelationIntegrationTest`（4 场景）与 `DiagnosisSymptomGuardTest`（1 场景）通过
- [x] 3.5 修复并发告警竞态：`AlertService.ingest` 锁键改为组织级 `org:<orgId>`，新增 `AlertIngestLockTest` 验证不同服务串行

## 4. 诊断守门与接口

- [x] 4.1 `DiagnosisRunService.submit` 对症状事故返回业务冲突错误并提示根因事故，不创建任务
- [x] 4.2 ``IncidentService.groupView` 与 `GET /api/incidents/{id}/group`，根因在前

## 5. 前端展示（先测后改）

- [x] 5.1 前端类型与列表/详情展示根因/症状与事故组；症状事故隐藏诊断按钮并提供根因跳转
- [x] 5.2 前端测试（20 文件 / 192 测试）、类型检查、构建通过

## 6. 端到端验证与收尾

- [x] 6.1 真实级联场景：注入 + 压测产生多个服务告警事故（9077–9080），确认症状事故挂到 `GRP-9077` 且根因为最下游资源类事故 9079（product-service）
- [x] 6.2 验证症状事故提交诊断被拒绝（409）并提示根因事故，根因事故可正常诊断（task 25 / report 9220，0.039102 元）；`GET /api/incidents/9078/group` 返回根因在前
- [x] 6.3 Java 全量（410 passed）、Python（144 passed）、前端（192 passed + build）、OpenSpec 门禁通过；写 `VERIFICATION.md` 后归档提交
