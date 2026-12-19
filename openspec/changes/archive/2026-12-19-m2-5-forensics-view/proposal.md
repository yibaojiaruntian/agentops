# Proposal

## Why

M2 交付了连接器抽象与真实数据源接入，但整个系统目前**看不到一次真实诊断**：数据库里零事故、零告警、零报告，前端事故详情页只有"诊断引擎接入将在 M3 完成"的占位文案。

同时，旧原型 `ops-console/` 里已经沉淀了一批高质量资产目前完全闲置：服务拓扑 SVG、告警漏斗、证据账本、报告卡四组面板（约 31KB Vue 组件 + 16KB 样式），以及**真实事故 97 的完整诊断产物**（`server-data-live/incident_20261216_132117/out_console_34/`：8 条证据、5 条排除项、4 条未获取项、费用 0.0324 元、三轮结论一致）。

M2.5 的作用是**把这些资产与真实数据搬进新工程**，做两件事：

1. 铺好 M3/M4 共用的数据底座——报告、步骤、证据三张表与只读查询接口（规格 6.6/6.7 已定义表结构，7.2 已列接口，但至今没有实现）。
2. 让事故详情页从"占位页"变成**能看到真实取证结果的工作台**，使 M3 的 Agent 跑起来时立刻有承接页面，而不是等到 M4 才发现要重做前端。

M2.5 不碰 Agent 循环（M3）、不做时间线独立页与人工复核（M4）、不做规则基线对比（M5）。

## What Changes

- **诊断产物表**：新增 `diagnosis_report`（规格 6.7）、`diagnosis_step`、`evidence`（规格 6.6）三张表，与 MyBatis 持久层风格一致；事故列表与详情所需的报告、步骤、证据具备落库与查询能力。
- **报告/步骤/证据只读接口**：`GET /api/incidents/{id}/report`、`/steps`、`/evidence`（规格 7.2 已列），M2.5 先提供只读，M3 由 Agent 写入。
- **服务拓扑接口**：`GET /api/incidents/{id}/topology`，从真实调用链（traces.json）重建服务依赖边与节点健康状态，取代旧原型的硬编码常量。
- **告警漏斗接口**：`GET /api/incidents/{id}/funnel`，按同簇告警做次生剥离与根因候选归并，**数量守恒**（原始 = 剥离 + 候选 + 待核查），取代旧原型的前端计算。
- **真实数据种子导入**：把真实事故 97 的告警簇（4 条，13:21 同窗口）、真实诊断报告、步骤与证据导入新库，作为可复现的演示基线；导入脚本幂等、可重放。
- **事故详情页工作台化**：三栏布局——左侧服务拓扑与告警漏斗，右侧报告结论卡与证据账本，保留 AI 调查进度区；证据编号化（E01/X1）并区分支持/排除/未获取，视觉沿用旧原型的 Aurora 暗色语言。
- **服务拓扑真实化**：调用链适配器从 Mock 骨架升级为**从 traces.json 真实重建**（M2 的 trace 适配器是纯 Mock 骨架）。

## Capabilities

### New Capabilities

- `diagnosis-artifacts`: 诊断产物的存储与查询契约——报告、步骤、证据的落库结构、按事故查询的返回形态、证据的来源/位置/观察三要素与支持或排除语义。
- `incident-forensics`: 事故取证视图契约——服务拓扑的服务依赖边与健康状态、告警漏斗的次生剥离与数量守恒规则。

### Modified Capabilities

（无。已发布的 `incident-lifecycle`、`alert-ingestion`、`connector-registry`、`datasource-query`、`project-foundation`、`service-health-chain` 的需求均不因本 change 改变。）

## Impact

- 新增 Java 代码：`model/DiagnosisReport.java`、`model/DiagnosisStep.java`、`model/Evidence.java`，`mapper/DiagnosisReportMapper.java` 等三个 Mapper 与 XML，`web/ReportController.java`，`service/TopologyService.java`，`service/AlertFunnelService.java`，`service/DiagnosisArtifactService.java`。
- 修改 `apps/console`：`infra/db/init.sql` 增加三张表（幂等）；`connector/TraceConnectorAdapter.java` 从 Mock 骨架改为真实 traces.json 重建；`application.yml` 增加取证样本根目录配置。
- 新增种子数据：`infra/db/seed/` 下的真实诊断产物与导入脚本（幂等、可重放）。
- 修改前端：`apps/frontend/src/pages/IncidentsDetailPage.vue` 重写为工作台三栏；新增 `components/TopologyPanel.vue`、`components/FunnelPanel.vue`、`components/EvidenceLedger.vue`、`components/ReportCard.vue`；`types/incident.ts` 与 `api/client.ts` 扩展。
- 不改动实验床 `cascade-fault-lab/`、旧原型 `ops-console/`、控制面 `ops-monitoring/`；不引入 Redis/RabbitMQ；不向服务器新增任何常驻组件；不产生任何大模型调用费用。
