# Tasks

## 1. LLM 客户端与契约

- [x] 1.1 实现 `llm_client.py`：OpenAI 兼容客户端（`openai` SDK），密钥读取顺序 进程环境变量 → `llm.apiKey` 配置 → `.env` 文件；`estimate_cost(usage, model, base_url)` 迁入 DeepSeek 官方价目表（空闲/高峰双档）；不打印密钥
- [x] 1.2 写 `test_llm_client.py` 覆盖：密钥优先级、占位符拒绝、费用估算（含缓存命中/未命中）、非官方通道费用为 None
- [x] 1.3 实现 `contract.py`：输出契约校验（`verdict` / `confidence` / `root_cause_service` / `fault_type` / `evidence` / `ruled_out` / `not_obtained` / `explanation` / `next_steps`），非法 JSON 或非法枚举降级 `abstain`，缺失字段补全
- [x] 1.4 写 `test_contract.py` 覆盖：合法输出原样通过、非法 JSON 降级、未知 verdict 归一为 abstain、证据缺字段拒绝、`fault_type` 按已发布口径校验、旧口径别名（oomkilled/net_loss 等）归到已发布集合

## 2. 工具注册表与工具集

- [x] 2.1 实现 `tool_registry.py`：`@tool` 装饰器注册（name/description/parameters schema），`get_schemas()` 返回 OpenAI `tools` 数组，`execute(name, args)` 永不抛异常且超长截断
- [x] 2.2 实现 Java 工具网关调用（`tools.py` 的 `ConsoleGateway`）：按工具名映射到 `POST /api/agent/tools/{tool}`，超时与错误都转文本
- [x] 2.3 实现 `query_metrics` 与 `query_logs`（走工具网关，返回**摘要化**观察：时序压成 first/last/min/max/mean + 首尾点，日志只留前 3 条样本与 matchCount，避免半截 JSON 撑爆上下文）
- [x] 2.4 实现 `get_service_state`、`get_trace`、`get_deploy_history`（返回 Mock 结构并显式标 `mock: true`）
- [x] 2.5 写 `test_tools.py` / `test_tool_summary.py`：注册表 schema 形状、execute 异常兜底、未知工具提示、Mock 工具带 mock 标注、超长截断、摘要压缩

## 3. 上下文构建与标签隔离

- [x] 3.1 实现 `context.py`：由事故 + 告警 + 工具观察拼装 system/user 上下文，做预算截断
- [x] 3.2 实现 `check_no_leak(text)` 与 `external_context_text(messages)`：**只扫外部上下文（排除我们自己的 system 提示词）**；词表是实验标签口径（label.json / root_cause_type / 注入参数等），输出契约字段名 `root_cause_service` 不算泄漏
- [x] 3.3 写 `test_context.py` / `test_leak_scope.py`：正常上下文通过、含标签词被拒绝、超预算截断、工具观察渲染、自身 system prompt 不被误判

## 4. 工具调用循环与证据账本

- [x] 4.1 实现 `loop.py`：`messages` 数组 + `client.chat.completions.create(model, messages, tools)` 循环；模型不出 `tool_calls` 即结束；tool 消息按 `tool_call_id` 回填；每轮可含多个 tool_call
- [x] 4.2 实现终止条件与降级：达到 `agent.maxRounds`、累计费用超 `llm.maxBudgetYuanPerRun`（调用后越线也立即停）、契约校验失败，三条都降级 `abstain` 并写原因
- [x] 4.3 实现 `evidence_ledger.py`：每次工具观察结构化为 evidence（source/locator/observation/supports），并产出步骤（round/title/tool/summary/evidence_refs）
- [x] 4.4 写 `test_loop.py`（mock LLM）：一次出结论、两轮工具后出结论、超轮数降级、超预算降级、未知工具不崩溃、证据与步骤产出正确

## 5. Python HTTP 接口

- [x] 5.1 在 `main.py` 增加 `POST /diagnose`（接收事故上下文、告警、回调地址与令牌、预算与轮数）与 `GET /diagnose/{taskId}`（查询任务状态）
- [x] 5.2 后台执行（`threading.Thread`）：执行循环 → 回调 Java 写步骤（每轮一条 `origin=agent`）/完成；执行前接入工具网关与标签自检；异常捕获并把 `status=FAILED` 回调
- [x] 5.3 写 `test_diagnose_api.py` / `test_run_task_steps.py` / `test_gateway_wiring.py`：提交任务返回 taskId、查询任务状态、参数校验 40001、未知任务 40401、步骤回写、网关接线

## 6. Java 诊断编排

- [x] 6.1 实现 `AgentClient`：调用 Python `POST /diagnose`（**显式 HTTP/1.1**——JDK 默认 h2c 升级会被 uvicorn h11 拒收导致空 body 400）；超时与连接失败转业务异常
- [x] 6.2 实现 `DiagnosisRunService`：建任务（PENDING）→ 事故置 `INVESTIGATING` → 调 Python → 任务置 `RUNNING` 并写 `external_ref`；Python 不可达时按状态机 `PENDING→RUNNING→FAILED` 置失败并记录错误；一次性令牌生成与校验
- [x] 6.3 改造 `POST /api/incidents/{id}/diagnoses` 走编排服务；新增 `POST /api/agent/tools/{tool}` 工具网关（映射到 `ConnectorService.query`，保留 `mock` 标注）
- [x] 6.4 实现内部回调 `POST /api/internal/runs/{taskId}/steps`（写 `diagnosis_step`，`origin=agent`）与 `POST /api/internal/runs/{taskId}/complete`（落库报告、证据、更新事故摘要与状态、任务置 COMPLETED/FAILED，重复回调幂等）
- [x] 6.5 写 Java 测试（`DiagnosisRunServiceTest` 5 个 + `AgentToolAndInternalControllerTest` 6 个）：编排成功路径、Python 不可达降级、令牌校验失败拒绝、回调完成写库与状态收敛、工具网关能力映射与 mock 透传

## 7. 配置与文档

- [x] 7.1 `config/project.template.json` 增加 `llm.agentModel`、`llm.apiKeyEnv`、`llm.envFile`、`llm.maxBudgetYuanPerRun`（0.08）、`agent.maxRounds`（5）；`ProjectConfig` 读取对应键
- [x] 7.2 更新 `README.md`：M3 诊断链路说明、内部回调契约、手动触发方式、令牌与密钥说明

## 8. 集成验证与门禁

- [x] 8.1 真实端到端（事故 9003，预算上限 0.08 元，用户已确认）：提交 `method=agent` → 任务 RUNNING → 模型多轮工具调用（query_metrics / query_logs 真实，get_service_state 等 mock 标注）→ 步骤 10 条落库（`origin=agent`）→ 报告 1 份（verdict=abstain，8 支持 / 3 排除 / 6 未获取）→ 证据 24 条 → 事故 COMPLETED；费用 0.013070 元、耗时 10.7s
- [x] 8.2 步骤回写生效验证：`diagnosis_step` 表可见 `origin=agent` 的 10 条步骤，`evidence_refs` 与证据编号对应
- [x] 8.3 标签隔离验证：`test_leak_scope.py` 确认自检只扫外部上下文（system 提示词里的契约字段名不再误报），命中实验标签词仍拒绝
- [x] 8.4 运行全部门禁（`openspec validate --all`、`git diff --check`、Java `mvn test`、Python `ruff`+`pytest`、前端 `typecheck`+`test`+`build`）并全部通过