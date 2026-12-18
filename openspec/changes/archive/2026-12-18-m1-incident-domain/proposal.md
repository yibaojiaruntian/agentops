# Proposal

## Why

M0 只交付了三端骨架与健康检查链路，业务上仍是空的：告警无处可接、事故无处可落，规格第 12 节定义的「首个可演示闭环」尚不存在。本 change 按《Aurora 复刻 详细开发规格》M1 里程碑落地事故域与告警接入，打通「录入/接收告警 → 生成事故 → 列表分组展示 → 进入详情」这条链路，为 M2 连接器与 M3 Agent 诊断提供真实的业务实体与数据落点。

## What Changes

- **数据库接入**：启用 MySQL 数据源（此前排除 `DataSourceAutoConfiguration`），新增建库建表脚本（`user` / `incident` / `alert` / `diagnosis_task` 四张表），并以 MyBatis（Mapper 接口 + XML 映射）实现数据访问；表结构严格对齐规格 6.1–6.8 的字段口径。
- **事故域**：事故 CRUD、状态机校验（`NEW → TRIAGED → INVESTIGATING → COMPLETED / FAILED`，非法跳转拒绝并返回业务错误码）、按状态分组的列表查询、详情查询。
- **告警接入**：`POST /api/webhook/alertmanager` 接收 Alertmanager 告警，按 `source + alert_name + service_name` 生成指纹去重；同指纹存在活动事故时合并追加而非新建；同服务多指标告警合并到同一事故；`resolved` 告警标记恢复，全部恢复后事故可进入收尾。
- **手动录入**：`POST /api/incidents` 站内手动录入告警（对应原型 09 表单），与 Webhook 走同一套去重合并逻辑。
- **诊断任务骨架**：`diagnosis_task` 表与状态机建单能力（任务编排的调用 Python 部分属 M3，本 change 只落库与状态流转）。
- **前端事故页**：事故列表页（状态分组、严重等级徽章、空态/加载态）、事故详情页骨架（事故头 + 摘要区 + 占位进度面板），替换 M0 的占位页。
- **接口**：事故列表/详情/创建/状态流转、告警列表与 Webhook 接收，统一响应体与错误码沿用 M0 约定。
- **测试**：单元测试覆盖指纹去重合并、resolved 处理、状态机非法跳转拒绝。

## Capabilities

### New Capabilities

- `incident-lifecycle`: 事故实体的生命周期契约——事故的创建、查询、按状态分组列表、状态机流转与非法跳转拒绝、人工手动录入入口。
- `alert-ingestion`: 告警接入契约——外部告警 Webhook 接收与解析、指纹生成与去重、活动事故合并、resolved 恢复处理、原始告警留存与查询。

### Modified Capabilities

- `project-foundation`: 配置边界扩展到新增的 MySQL 数据源（凭据从模板+本机配置合并得到，不入库）；健康检查的 `dbConfigured` 由「配置是否填写」升级为「数据源是否实际可连通」。

## Impact

- 新增 Java 代码：`model/`（POJO）、`mapper/`（MyBatis Mapper 接口与 XML）、`service/`（IncidentService、AlertService、IncidentStateMachine）、`web/`（IncidentController、AlertWebhookController）、数据库初始化脚本。
- 修改 `apps/console`：启用 `DataSourceAutoConfiguration`、接入 HikariCP 与 MySQL 驱动与 MyBatis、`application.yml` 补 MyBatis 配置、`ProjectConfig` 补数据源读取、`HealthService` 改为真实探测数据库连通性。
- 新增 `infra/` 数据库初始化脚本（建库 `agentops` 与建表），可复现地初始化本机 MySQL 8。
- 新增前端页面：`apps/frontend/src/pages/IncidentsPage.vue` 重写为真实列表页、新增 `IncidentsDetailPage.vue` 详情骨架、`api/client.ts` 增加事故与告警调用、路由新增 `/incidents/:id`。
- 本机 MySQL 8（`127.0.0.1:3306`）将被实际使用，库名 `agentops`；密码已由用户填入 `config/user.project.json`（不入库）。
- 不修改实验床 `cascade-fault-lab/`、旧原型 `ops-console/`、`ops-monitoring/`；不引入 Redis/RabbitMQ；不引入 Flyway/Liquibase（用脚本初始化，避免额外依赖）。
