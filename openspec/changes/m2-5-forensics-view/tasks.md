# Tasks

## 1. 诊断产物数据模型

- [x] 1.1 在 `infra/db/init.sql` 增加 `diagnosis_report`（规格 6.7）、`diagnosis_step`、`evidence`（规格 6.6）三张表（幂等），并用 MySQL CLI 执行验证表存在
- [x] 1.2 实现 `model/DiagnosisReport.java`、`model/DiagnosisStep.java`、`model/Evidence.java` 三个 POJO
- [x] 1.3 实现三个 Mapper 接口与 XML（insert/selectByIncident/latest/selectByIncident 等），并验证 `mvn test` 通过

## 2. 报告 / 步骤 / 证据查询

- [x] 2.1 实现 `DiagnosisArtifactService`（报告最新一条、步骤按轮次有序、证据按事故查询）
- [x] 2.2 实现 `GET /api/incidents/{id}/report`、`/steps`、`/evidence`，验证统一响应体、无报告返回空结果、不存在事故返回 404
- [x] 2.3 写接口层测试覆盖三种情形（有报告、无报告、事故不存在），验证错误码符合规格

## 3. 服务拓扑

- [x] 3.1 实现 `TraceTopologyService` 从 traces.json 真实重建服务依赖边与调用统计（替代初稿里写的 `TraceConnectorAdapter`：拓扑重建属于取证域，放 `service/` 而不是 `connector/`，避免与 M2 的连接器抽象职责重叠）
- [x] 3.2 实现 `SampleResolver`（按事故开始时间匹配样本目录，容差 2 分钟）与 `TopologyService`（节点健康状态、根因与下游标注）
- [x] 3.3 实现 `GET /api/incidents/{id}/topology`，验证有样本返回真实边、无样本返回明确不可用原因
- [x] 3.4 写单元测试验证边聚合正确性与无样本时的不可用语义

## 4. 告警漏斗

- [x] 4.1 实现 `AlertFunnelService`：同簇告警（事件窗口 ±5 分钟）→ 根因服务直接下游判次生 → 根因服务告警合并计 1 个候选 → 其余待核查
- [x] 4.2 实现 `GET /api/incidents/{id}/funnel`，返回各级数量与判定依据
- [x] 4.3 写单元测试验证**数量守恒**（原始 = 剥离 + 候选 + 待核查）、下游剥离、无报告不剥离、同服务合并计数

## 5. 真实数据种子导入

- [x] 5.1 整理真实诊断产物到 `infra/db/seed/`（report_run_1.json 报告、summary.json 汇总、alerts_97.json 四条告警、steps_reconstructed.json 还原步骤）。**不复制 traces.json**：拓扑始终读原始取证样本目录，保证与源产物一致
- [x] 5.2 编写幂等导入脚本（`generate_seed_sql.py` 生成 + `import_seed.ps1` 导入，可重复执行）
- [x] 5.3 执行导入并验证：事故列表出现 4 条事故、详情接口返回真实报告与 8 条证据
- [x] 5.4 验证种子数据标注了来源（model/method/cost/source_note），前端不伪装成实时诊断；**产物里没有的字段一律留空**（`next_steps` 为 NULL、严重级别按系统默认 medium），不手工补写

## 6. 前端事故详情页工作台化

- [x] 6.1 提炼旧原型视觉语言为新前端 design token（暗色面板、等宽字体、面板头图标），扩展 `styles.css`
- [x] 6.2 实现 `TopologyPanel.vue`（SVG 服务依赖图，根因/受影响/健康分色）
- [x] 6.3 实现 `FunnelPanel.vue`（四级漏斗 + 数量守恒说明 + 逐条判定依据）
- [x] 6.4 实现 `EvidenceLedger.vue`（编号 E01/X1/N1，区分支持/排除/未获取）
- [x] 6.5 实现 `ReportCard.vue`（结论、置信度、根因、处置建议、来源标注）
- [x] 6.6 重写 `IncidentsDetailPage.vue` 为左（拓扑 + 漏斗）/右（报告 + 证据账本 + AI 进度）布局
- [x] 6.7 扩展 `types/forensics.ts` 与 `api/client.ts`，写前端测试覆盖新接口解包与错误抛出
- [x] 6.8 验证 `npm run typecheck`、`npm run test`、`npm run build` 全部通过

## 7. 集成验证与文档

- [x] 7.1 浏览器实测详情页：拓扑渲染、漏斗守恒、证据编号、报告来源标注、1280 宽无横向溢出、无 console 报错
- [x] 7.2 验证接口返回的真实数据与种子产物逐字一致（不靠 Mock）：8 条支持性证据的 locator / observation / source 与 `report_run_1.json` 完全相同
- [x] 7.3 更新 `README.md`（诊断产物接口、种子导入步骤、取证视图说明、PowerShell 管道编码坑的规避方式）
- [x] 7.4 运行全部门禁（`openspec validate --all`、`git diff --check`、Java `mvn test`、Python `ruff`+`pytest`、前端 `typecheck`+`test`+`build`）并全部通过
