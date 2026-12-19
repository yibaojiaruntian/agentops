# Proposal

## Why

M3 已打通「提交诊断 → Python Agent 工具取证 → 步骤/证据回写 → 报告落库」，但产物只有接口没有消费面：事故详情页的「AI 调查进度」仍是静态占位，报告卡片缺处置建议与术语高亮，人工复核没有提交入口，`incident.review_status/review_note/reviewer/reviewed_at` 四列自 M1 建表以来一直空闲。按《Aurora 复刻 详细开发规格》M4 里程碑，需要把已有诊断产物变成可回放、可复核的前端工作台。

另外，M3 的 5 个工具里只有 `query_metrics` / `query_logs` 真正走了 Java 工具网关，`get_service_state` / `get_trace` / `get_deploy_history` 是 Python 本地直接返回 mock JSON——同一套工具两种执行路径，且「工具执行在 Java 控制面」的架构声明有例外。本 change 把这 3 个工具一并为经 Java 工具网关调用：Python 仍只负责 schema、摘要与账本，Java 用连接器骨架适配器返回带 `mock: true` 标注的结构，换真实源时 agent 侧零改动。

## What Changes

- **工具链路统一（并入 M4）**：
  - Python：`get_service_state` / `get_trace` / `get_deploy_history` 改经 `ConsoleGateway` 调用 Java 工具网关，与 `query_metrics` / `query_logs` 同一路径；新增三个摘要化函数（服务状态、调用链、部署历史），保留 `mock` 标注。
  - Java：`Query` 请求增加 `traceId`、结果增加 `deployments`；`AgentToolController` 透传 `traceId` 并返回 `deployments`；注册 `service.state` 与 `deploy.history` 两个骨架适配器（返回 `mock: true`），内置连接器清单同步新增「服务状态」「部署历史」两条。
- **诊断产物接口**：
  - `GET /api/incidents/{id}/steps` 步骤视图增加 `origin`（`agent` 实时工具调用 / `reconstructed` 由历史报告还原）。
  - 新增 `POST /api/incidents/{id}/review`：人工复核提交（结论 `accepted` 采纳 / `deviated` 有偏差 + 备注），校验规则：结论枚举合法、事故存在、已有诊断报告、`deviated` 必须附备注；复核字段落库到 `incident` 四列并返回更新后的事故视图。
- **前端工作台**：
  - 新增 `StepsTimeline`：按轮次展示调查步骤、命令块（工具名 + 摘要）、证据引用胶囊；支持逐步回放（首步/下一步/自动播放/展开全部）与空态。
  - 新增 `ReviewPanel`：采纳 / 有偏差 + 备注提交，回显复核结论、备注、复核人与时间；无报告时禁用并说明原因；提交中/失败态齐全。
  - `ReportCard`：Incident Summary / Root Cause / Suggested Next Steps 三块齐备；对根因服务、故障类型术语做安全高亮（不用 `v-html`），证据计数可点击定位到账本。
  - `EvidenceLedger`：支持外部高亮定位（按证据编号高亮并滚动到对应条目）。
  - 详情页接入 `steps` 拉取与上述面板，替换静态「AI 调查进度」占位；加载态/异常态/空态齐全，无横向溢出。
- **文档**：README 增补 M4 时间线与复核说明；VERIFICATION 记录验收证据。

## Capabilities

### New Capabilities

- `diagnosis-review`：人工复核契约——提交接口、结论枚举、备注校验、落库字段与回显。

### Modified Capabilities

- `agent-tool-loop`：五个工具 MUST 全部经 Java 工具网关获取数据；mock 标注由 Java 适配器给出并由工具原样转述。
- `diagnosis-artifacts`：调查步骤返回值 MUST 含来源 `origin`。
- `datasource-query`：调用链、服务状态、部署历史三类能力查询的入参与返回结构（含 `traceId`、`deployments` 与 Mock 标注）。

## Impact

- Python：`apps/agent/src/agentops_agent/tools.py`、对应测试。
- Java：`connector/Query.java`、`connector/SkeletonConnectorAdapter.java`、`connector/BuiltinConnectors.java`、新增骨架适配器装配、`web/AgentToolController.java`、`mapper/IncidentMapper.java` + XML、`service/DiagnosisArtifactService.java`、`web/ReportController.java`、测试。
- 前端：`types/forensics.ts`、`types/incident.ts`、`api/client.ts`、`stores/forensics.ts`、`stores/incidents.ts`、新增 `components/StepsTimeline.vue`、`components/ReviewPanel.vue`、改造 `ReportCard.vue` / `EvidenceLedger.vue` / `pages/IncidentsDetailPage.vue`、测试。
- 无新增表：复核复用 `incident` 已有四列。
