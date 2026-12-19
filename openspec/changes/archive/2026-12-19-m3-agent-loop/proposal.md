# Proposal

## Why

M2.5 把旧原型的取证面板与真实历史诊断产物迁进了新工程，但系统仍然只有「看历史」的能力：事故详情页的 AI 进度区是静态的，Python 引擎只有一个 `/health`，Java 的 `POST /api/incidents/{id}/diagnoses` 只建单不派活。M3 按《Aurora 复刻 详细开发规格》第 10 节与 M3 里程碑，把「Agent 按需调用工具取证、产出可回溯结论」的闭环打通：后端起任务 → 调 Python → LLM 在工具循环里取证 → 步骤与证据回写 → 报告落库 → 事故状态收敛。

本 change 同时落实规格第 10.3 节的上下文工程要求：Agent 读到的上下文只来自事故信息、告警与工具观察，不碰评测标签（`label.json` 与带样本目录名的实验日志行）；工具与循环的每一步都留下可复核的记录，证据账本才不是摆设。

## What Changes

- **Python 诊断引擎**：
  - OpenAI 兼容的 LLM 客户端（`openai` SDK）：从环境变量或 `D:/item/ops-agent/.env` 运行时读取密钥，不落盘不写日志；按 DeepSeek 官方价目估算费用，单次任务费用超过 `llm.maxBudgetYuanPerRun` 即停止。
  - 装饰器风格的工具注册表与 5 个工具：`query_metrics`、`query_logs` 走 Java 工具网关查真实数据源；`get_service_state`、`get_trace`、`get_deploy_history` 返回 Mock 结构并显式标注 `mock: true`（与 M2 骨架连接器口径一致）。
  - 上下文构建：由事故、告警与工具观察拼装，做脱敏与标签泄漏自检（命中即拒绝发起模型调用），超预算截断。
  - 工具调用循环（`threading.Thread` 执行或 FastAPI BackgroundTasks）：决策 → 执行工具 → 观察入账 → 再决策 → 输出结论；限制最大轮数；模型不出结论或超出预算时降级 `abstain`。
  - 输出契约校验：必填字段补全、枚举归一、非法 JSON 降级 `abstain`。
  - 证据账本：把每次工具观察结构化为 evidence，并把步骤（round/title/tool/summary/evidenceRefs）回写 Java。
  - HTTP 接口：`POST /diagnose`（接收任务并异步执行）、`GET /diagnose/{taskId}`（查询任务状态）。
- **Java 控制台**：
  - `DiagnosisRunService`：`POST /api/incidents/{id}/diagnoses` 改建单为真实编排——建任务（PENDING）、事故置 `INVESTIGATING`、调 Python `POST /diagnose`、任务置 `RUNNING` 并记录 `external_ref`；Python 不可达时任务与事故都置 `FAILED` 并记录错误。
  - 工具网关 `POST /api/agent/tools/{tool}`：把 Agent 的工具调用映射到 M2 的 `ConnectorService.query(capability, ...)`，保留 `mock` 标注。
  - 内部回调接口：`POST /api/internal/runs/{taskId}/steps`、`POST /api/internal/runs/{taskId}/complete`，用提交任务时下发的一次性内部令牌校验。
  - 完成回调：报告、步骤、证据三类产物落库，事故 `summary/root_cause/next_steps` 更新，事故与任务置 `COMPLETED`；失败回调把错误落库并置 `FAILED`。
- **配置**：`config/project.template.json` 增加 `llm.agentModel` 与 `agent.maxRounds`（默认 5）；`server.internal` 不落配置（令牌运行时生成）。
- **文档**：`README.md` 增加 M3 诊断链路说明、内部回调契约与手动触发方式。

## Capabilities

### New Capabilities

- `agent-tool-loop`：Python 诊断引擎的 Agent 闭环契约——工具注册与执行、上下文构建与标签隔离、LLM 预算控制、工具调用循环、输出契约校验与证据账本。
- `diagnosis-orchestration`：Java 控制台的诊断编排契约——任务提交、调用 Python、工具网关、内部回调（步骤/完成/失败）与状态收敛。

### Modified Capabilities

- `incident-lifecycle`：事故的 `POST /api/incidents/{id}/diagnoses` 从「只建单」变为「建单并派发」，并新增诊断链路对事故状态的推进（NEW → INVESTIGATING → COMPLETED/FAILED）。

## Impact

- 新增 Python 模块：`llm_client.py`、`tool_registry.py`、`tools/`、`context.py`、`loop.py`、`contract.py`、`evidence_ledger.py`；`main.py` 增加 `/diagnose` 路由与后台执行；`pyproject.toml` 增加 `openai` 依赖。
- 新增 Java 代码：`service/DiagnosisRunService.java`、`service/AgentClient.java`、`web/AgentToolController.java`、`web/InternalRunController.java`、`web/dto` 扩展；`IncidentController` 的 `createTask` 改走编排服务；`DiagnosisStepMapper`/`DiagnosisReportMapper`/`EvidenceMapper` 可能补 insert 方法（已有方法复用）。
- 修改 `config/project.template.json`（`llm.agentModel`、`agent.maxRounds`）与 `README.md`。
- 不改动实验床 `cascade-fault-lab/`、旧原型 `ops-console/`、`ops-monitoring/`；不引入 Redis/RabbitMQ；不向服务器新增任何常驻组件。
- 费用：联调调用 DeepSeek 官方 API，单次任务预算上限沿用 `0.08 元`（配置项 `llm.maxBudgetYuanPerRun`），联调前先给出估算上限并留给用户确认。
