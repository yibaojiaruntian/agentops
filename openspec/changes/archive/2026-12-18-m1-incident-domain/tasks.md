# Tasks

## 1. 数据库与数据源

- [x] 1.1 写 `infra/db/init.sql`（建库 `agentops` + `user`/`incident`/`alert`/`diagnosis_task` 四表，字段对齐规格 6.1–6.8，`CREATE ... IF NOT EXISTS` 幂等），并用 MySQL CLI 执行验证四张表存在
- [x] 1.2 在 `apps/console/pom.xml` 加 `mybatis-spring-boot-starter`，并验证 `mvn -q -DskipTests package` 成功
- [x] 1.3 实现 `DataSourceConfig`（按 `ProjectConfig` 的 mysql.* 构造 HikariDataSource 并注册为 Bean），移除 `application.yml` 中的 `DataSourceAutoConfiguration` 排除项，并验证启动时 `SELECT 1` 可连通本机 MySQL
- [x] 1.4 改 `HealthService` 为真实探测数据库连通性（2s 超时、失败降级 false 不抛异常），并验证库可达时 `/api/health` 的 `dbConfigured` 为 true

## 2. POJO 与 Mapper

- [x] 2.1 实现 POJO `Incident`（title/severity/urgency/priority/serviceName/status/source/fingerprint/summary/rootCause/nextSteps/runbookLink/startedAt/resolvedAt/reviewStatus/reviewNote/reviewer/reviewedAt + createdAt/updatedAt）与 `IncidentMapper` 接口 + XML 映射，并验证 `mvn test` 通过
- [x] 2.2 实现 POJO `Alert`（incidentId/source/alertName/rawPayload/status/receivedAt/resolvedAt/fingerprint）与 `DiagnosisTask`（incidentId/method/status/externalRef/error + createdAt/updatedAt）及对应 Mapper，并验证 `mvn test` 通过
- [x] 2.3 实现 `User` POJO（username/passwordHash/displayName/email/createdAt）与 `UserMapper`，并验证 `mvn test` 通过
- [x] 2.4 实现 Mapper 与 XML（`IncidentMapper` 按指纹+活动状态/按服务名/按状态条件查询、`AlertMapper` 按事故查询与计数、`DiagnosisTaskMapper`、`UserMapper`），并验证 `mvn test` 通过

## 3. 事故域服务与接口

- [x] 3.1 实现 `IncidentStateMachine`（合法迁移表 + 终态无出边），并写单元测试穷举合法与非法迁移，验证非法迁移抛业务冲突异常
- [x] 3.2 实现 `IncidentService`（创建时按指纹复用活动事故、摘要更新、状态流转校验、详情聚合告警），并写单元测试验证同指纹复用不增加事故数
- [x] 3.3 实现事故列表按状态分组查询（支持 status 与 serviceName 过滤，空列表返回空分组），并写单元测试验证分组与过滤
- [x] 3.4 实现 `POST /api/incidents`（手动录入）、`GET /api/incidents`、`GET /api/incidents/{id}`、`PATCH /api/incidents/{id}/status`、`PATCH /api/incidents/{id}/summary`，并验证统一响应体与错误码（成功 code=0、缺失 40401、非法流转 40901）
- [x] 3.5 实现诊断任务建单与状态流转（`POST /api/incidents/{id}/diagnoses` 创建任务、`PATCH /api/diagnoses/{id}/status`），并写单元测试验证 PENDING 不可直接置 COMPLETED

## 4. 告警接入服务与接口

- [x] 4.1 实现 `AlertFingerprint`（`source|alertName|serviceName`）纯函数，并写单元测试验证相同组合一致、不同服务名不同
- [x] 4.2 实现告警负载解析器（兼容 Alertmanager 聚合格式与扁平格式，归一化为同一内部模型），并写单元测试覆盖两种格式与缺字段场景
- [x] 4.3 实现 `AlertService`（同指纹活动事故合并追加、同服务多指标并入同一活动事故、resolved 标记恢复、全部恢复后标记事故已恢复），并写单元测试验证重复告警不新建事故且告警条数递增
- [x] 4.4 实现 `POST /api/webhook/alertmanager` 与 `GET /api/alerts?incidentId=`（不存在事故返回空列表），并验证返回受理结果与关联事故标识
- [x] 4.5 写端到端式单元测试（Service 层串联）：录入告警 → 生成事故 → 重复告警合并 → resolved 恢复，并验证事故与告警条数变化符合规格

## 5. 前端事故页

- [x] 5.1 扩展 `apps/frontend/src/api/client.ts`（事故列表/详情/创建/状态流转/告警列表），并写 API 层测试验证统一响应体解包与错误抛出
- [x] 5.2 新增 Pinia store `stores/incidents.ts`（列表状态、状态分组、详情加载、loading/error 标记），并写 store 单测验证分组与加载状态
- [x] 5.3 重写 `IncidentsPage.vue`（按状态分组列表、严重等级徽章、状态芯片、加载骨架、空态、点击进详情），并验证空数据时显示空态不报错
- [x] 5.4 新增 `IncidentsDetailPage.vue`（事故头 + 摘要区 + 原始告警列表 + 占位进度面板）与路由 `/incidents/:id`，并验证从列表点击可进入详情并回显标题/等级/服务/状态
- [x] 5.5 验证前端 `npm run typecheck`、`npm run test`、`npm run build` 全部通过

## 6. 集成验证与文档

- [x] 6.1 执行 `infra/db/init.sql` 并启动三端，验证 `GET /api/health` 的 `dbConfigured` 为 true 且 `agentReachable` 为 true
- [x] 6.2 用 curl/PowerShell 跑通闭环：Webhook 告警 → 事故 → 重复告警合并 → 列表分组 → 详情查询 → resolved 恢复，并验证每步返回符合规格
- [x] 6.3 浏览器实测前端：列表分组渲染、详情跳转、空态、1280 宽无横向溢出、无 console 报错
- [x] 6.4 更新 `README.md`（数据库初始化步骤、新增启动顺序与接口清单），并验证文档命令可照抄执行
- [x] 6.5 运行全部门禁（`openspec validate --all`、`git diff --check`、Java `mvn test`、Python `ruff`+`pytest`、前端 `typecheck`+`test`+`build`）并全部通过
