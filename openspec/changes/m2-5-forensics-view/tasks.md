# Tasks

## 1. 诊断产物数据模型

- [ ] 1.1 在 `infra/db/init.sql` 增加 `diagnosis_report`（规格 6.7）、`diagnosis_step`、`evidence`（规格 6.6）三张表（幂等），并用 MySQL CLI 执行验证表存在
- [ ] 1.2 实现 `model/DiagnosisReport.java`、`model/DiagnosisStep.java`、`model/Evidence.java` 三个 POJO
- [ ] 1.3 实现三个 Mapper 接口与 XML（insert/selectByIncident/latest/selectByIncident 等），并验证 `mvn test` 通过

## 2. 报告 / 步骤 / 证据查询

- [ ] 2.1 实现 `DiagnosisArtifactService`（报告最新一条、步骤按轮次有序、证据按事故查询）
- [ ] 2.2 实现 `GET /api/incidents/{id}/report`、`/steps`、`/evidence`，验证统一响应体、无报告返回空结果、不存在事故返回 404
- [ ] 2.3 写接口层测试覆盖三种情形（有报告、无报告、事故不存在），验证错误码符合规格

## 3. 服务拓扑

- [ ] 3.1 实现 `TraceConnectorAdapter` 从 traces.json 真实重建服务依赖边与调用统计，替换 M2 的 Mock 骨架
- [ ] 3.2 实现 `SampleResolver`（按事故开始时间匹配样本目录，容差 2 分钟）与 `TopologyService`（节点健康状态、根因与下游标注）
- [ ] 3.3 实现 `GET /api/incidents/{id}/topology`，验证有样本返回真实边、无样本返回明确不可用原因
- [ ] 3.4 写单元测试验证边聚合正确性与无样本时的不可用语义

## 4. 告警漏斗

- [ ] 4.1 实现 `AlertFunnelService`：同簇告警（事件窗口 ±5 分钟）→ 根因服务直接下游判次生 → 根因服务告警合并计 1 个候选 → 其余待核查
- [ ] 4.2 实现 `GET /api/incidents/{id}/funnel`，返回各级数量与判定依据
- [ ] 4.3 写单元测试验证**数量守恒**（原始 = 剥离 + 候选 + 待核查）、下游剥离、无报告不剥离、同服务合并计数

## 5. 真实数据种子导入

- [ ] 5.1 整理真实诊断产物到 `infra/db/seed/`（run_1.json 报告、summary.json 汇总、4 条告警、traces.json 样本副本）
- [ ] 5.2 编写幂等导入脚本（可重复执行），导入事故、告警、报告、步骤、证据
- [ ] 5.3 执行导入并验证：事故列表出现 4 条事故、详情接口返回真实报告与 8 条证据
- [ ] 5.4 验证种子数据标注了来源（model/method/cost），前端不伪装成实时诊断

## 6. 前端事故详情页工作台化

- [ ] 6.1 提炼旧原型视觉语言为新前端 design token（暗色面板、等宽字体、面板头图标），扩展 `styles.css`
- [ ] 6.2 实现 `TopologyPanel.vue`（SVG 服务依赖图，根因/受影响/健康分色）
- [ ] 6.3 实现 `FunnelPanel.vue`（四级漏斗 + 数量守恒说明 + 逐条判定依据）
- [ ] 6.4 实现 `EvidenceLedger.vue`（编号 E01/X1，区分支持/排除/未获取）
- [ ] 6.5 实现 `ReportCard.vue`（结论、置信度、根因、处置建议、来源标注）
- [ ] 6.6 重写 `IncidentsDetailPage.vue` 为左（拓扑 + 漏斗）/右（报告 + 证据账本 + AI 进度）布局
- [ ] 6.7 扩展 `types/incident.ts` 与 `api/client.ts`，写前端测试覆盖新接口解包与错误抛出
- [ ] 6.8 验证 `npm run typecheck`、`npm run test`、`npm run build` 全部通过

## 7. 集成验证与文档

- [ ] 7.1 浏览器实测详情页：拓扑渲染、漏斗守恒、证据编号、报告来源标注、1280 宽无横向溢出、无 console 报错
- [ ] 7.2 验证接口返回的真实数据与种子产物逐字一致（不靠 Mock）
- [ ] 7.3 更新 `README.md`（诊断产物接口、种子导入步骤、取证视图说明）
- [ ] 7.4 运行全部门禁（`openspec validate --all`、`git diff --check`、Java `mvn test`、Python `ruff`+`pytest`、前端 `typecheck`+`test`+`build`）并全部通过
