# Tasks

## 1. 工具链路统一（5 个工具全部走 Java 网关）

- [x] 1.1 Python：`tools.py` 中 `get_service_state` / `get_trace` / `get_deploy_history` 改走 `_call_gateway`，新增 `_summarize_service_states` / `_summarize_traces` / `_summarize_deployments`，保留 `mock` 字段与错误透传；工具描述去掉「M3 保持骨架」等过时措辞
- [x] 1.2 Python 测试：三个工具的网关调用路径与 payload、摘要压缩、mock 标注保留、网关不可用时的可读错误；更新依赖旧本地 mock 的用例
- [x] 1.3 Java：`Query.QueryRequest` 增加 `traceId`、`Query.QueryResult` 增加 `deployments`（新增 `Deployment` 记录与 `ofDeployments` 工厂），修正全部构造点
- [x] 1.4 Java：`AgentToolController` 透传 `traceId`、返回 `deployments`；`SkeletonConnectorAdapter` 支持服务状态与部署历史能力并返回 mock 占位；新增装配把 `service.state` / `deploy.history` 两个骨架适配器注册进注册表
- [x] 1.5 Java：`BuiltinConnectors` 新增「服务状态」「部署历史」两条 mock 连接器定义；更新受影响的连接器测试断言
- [x] 1.6 Java 测试：网关对 5 个工具的能力映射与 mock 透传（含 `get_trace` 的 traceId、`get_deploy_history` 的 deployments）

## 2. 诊断产物接口扩展

- [x] 2.1 `DiagnosisArtifactService.StepView` 增加 `origin`，`ReportController` 无需改签名
- [x] 2.2 `IncidentMapper` 新增 `updateReview(id, reviewStatus, reviewNote, reviewer, reviewedAt, updatedAt)` + XML
- [x] 2.3 `ReportController` 新增 `POST /api/incidents/{id}/review`（服务层校验：事故存在、结论枚举、必须已有报告、`deviated` 必须备注），返回 `{incident}`
- [x] 2.4 Java 测试：复核成功落库并回显、非法结论拒绝、无报告拒绝、有偏差缺备注拒绝、步骤视图含 origin

## 3. 前端 M4 工作台

- [x] 3.1 类型与 API：`DiagnosisStep`、步骤接口、复核接口与载荷类型；forensics store 增 `steps` 拉取与状态
- [x] 3.2 `StepsTimeline.vue`：轮次分组、命令块（工具名 + 摘要）、证据引用胶囊、逐步回放控制（首步/下一步/自动播放/展开全部）、空态
- [x] 3.3 `ReviewPanel.vue`：采纳/有偏差 + 备注提交、回显复核结论/备注/复核人/时间、无报告禁用说明、提交中与错误态
- [x] 3.4 `ReportCard.vue`：三块结论齐备 + 根因服务/故障类型术语高亮 + 证据计数可点击联动
- [x] 3.5 `EvidenceLedger.vue`：接收 `highlightId` 高亮并滚动定位
- [x] 3.6 `IncidentsDetailPage.vue`：接入时间线与复核面板，替换静态占位；空态/加载态/异常态齐全
- [x] 3.7 前端测试：新增 `StepsTimeline` / `ReviewPanel` 用例、更新详情页 fetch mock 与 store 测试；typecheck、test、build 全过

## 4. 文档与验证

- [x] 4.1 README 增补 M4 时间线、复核与工具网关统一说明
- [x] 4.2 全量门禁：`openspec validate --all`、Java 测试、Python ruff+pytest、前端 typecheck+test+build
- [x] 4.3 本机端到端复核：5 个工具网关实测返回、复核接口提交与回显（验证后恢复种子基线）
- [x] 4.4 `VERIFICATION.md` 记录验收证据并归档 M4 change
