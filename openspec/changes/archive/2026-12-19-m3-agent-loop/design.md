# Design

## Context

M2.5 已交付诊断产物三表（`evidence` / `diagnosis_report` / `diagnosis_step`）与只读接口，但诊断链路本身尚未存在：Python 引擎只有 `/health`，Java 建的任务没有任何执行者。M3 要打通「后端起任务 → Python Agent 用工具取证 → 回写步骤与证据 → 报告落库 → 状态收敛」。

**参考实现**：`D:/item/nami_study/agent/`（用户指定的 Agent 写法）。可借鉴的四点：

| nami_study 写法 | M3 对应 |
| --- | --- |
| `@tool(name, description, parameters)` 装饰器注册工具，`get_schemas()` 直接产出 OpenAI `tools` 数组 | 同款注册表；`get_schemas()` 原样返回给 SDK，不手写 function calling 协议 |
| `execute(name, args)` 永不抛异常、永远返回字符串、超长截断 | 工具执行统一包一层：任何异常变成 `Error: ...` 文本回传，模型可换路重试 |
| `messages` 数组 + `client.chat.completions.create(model, messages, tools)`；模型不出 `tool_calls` 即结束；tool 消息按 `tool_call_id` 回填 | 同款循环；这正是 OpenAI function calling 的标准形态，比自建协议稳 |
| 分层预算：超 SOFT 清旧工具结果、超 HARD 摘要压缩 | M3 简化为「单次任务轮数上限 + 累计费用上限」，不做跨轮会话压缩（诊断是一次性任务，不是长会话） |
| `Session` 持久化到 `my-agent/session/*.json` | M3 不落盘会话：每起任务一个 `RunState`，进程内存在，回写 Java 后丢弃 |

不借鉴的部分：`run_shell` / 文件读写等本地执行工具（本系统工具是只读取证，**不做任何修复动作**）；权限弹窗（诊断是无人值守的异步任务，没有交互面）。

## Goals / Non-Goals

**Goals:**
- 一次 `POST /api/incidents/{id}/diagnoses` 能驱动完整诊断并落库报告、步骤、证据。
- 工具调用每一步都进证据账本，结论可回溯到工具观察。
- 上下文不出现评测标签，超预算/超轮数有明确降级（`abstain`）。
- LLM 密钥只在运行时读取，不出现在代码、日志、数据库与接口返回里。
- 未接真实源的工具显式 `mock: true`，不伪装。

**Non-Goals:**
- 不做规则基线与 LLM 单轮的三路评测（属 M5 的评测框架）。
- 不做前端时间线可视化与报告页（属 M4）；M3 只保证接口与产物可被 M4 消费。
- 不做真实 `get_service_state`（SSH 采集）与 `get_deploy_history`（git 对接）；M3 保持 Mock 并标注。
- 不做多轮对话、人工追问与中断重连（v1 诊断是一次性异步任务）。

## Decisions

- **通信形态：Java 调 Python，Python 异步执行后回调 Java。** Python 侧 `POST /diagnose` 只做参数校验并立即返回 `taskId`，执行放到后台线程；步骤/完成通过回调接口推回 Java。理由：规格 9.1 明确「Python 后台执行（BackgroundTasks / asyncio 任务）」，且 M3 验收要求「失败有降级与错误记录」——回调让失败可落库，而不是靠 Java 轮询猜测。
- **内部回调鉴权：一次性令牌。** Java 提交任务时在请求体里带 `callbackToken`（随机 UUID），Python 回调时原样带回，Java 校验令牌与 `taskId` 匹配。理由：`/api/internal/**` 没有其它鉴权，规格 9.4 要求「内部标识校验」；一次性令牌比静态共享密钥简单且不会随配置泄漏。令牌只在内存与任务表 `external_ref` 的哈希里存在（v1 存明文到 `external_ref` 以便排查，配置分离仍成立）。
- **工具调用走 Java 工具网关。** Python 工具不直连 Prometheus/日志文件，而是 `POST {consoleBaseUrl}/api/agent/tools/{tool}`，由 Java 映射到 M2 的 `ConnectorService.query(capability, ...)`。理由：M2 已把数据源访问收敛为连接器；再直连会破坏「新增数据源不改主流程」的架构承诺。工具网关返回 `mock` 标注，Python 侧原样转述。
- **`get_trace` 用 M2 的真实拓扑重建做底座还是保持 Mock？** M3 保持 Mock。理由：M2.5 的 `TraceTopologyService` 读的是本地取证样本目录（按事故时间匹配），而不是实时数据源；把它包装成「工具」会让 Agent 在无样本的事故上得到「不可用」，与工具说明不符。M3 先把 `get_trace` 的 Mock 结构与 `mock: true` 跑通，真实化留到 M4/M5 评估。
- **工具错误永不抛异常。** 参考 nami_study 的 `execute()`：工具层捕获一切异常并返回可读文本（`Error: 类型: 消息`），模型能据此换工具或结束。理由：一次工具失败不应终止整个诊断；也让循环主流程与工具解耦。
- **输出契约的 verdict/confidence 取值。** 沿用 M2.5 已落库并已在冻结种子里的口径：`verdict ∈ {likely, possible, unlikely, abstain}`；`confidence ∈ {strong, moderate, weak}`；`fault_type ∈ {cpu, memory, network, mq, slow_sql, disk, exception}`（注意 frontend 的 `FAULT_TYPE_LABELS` 用 `memory`/`network`/`mq`，与 M2.5 种子里的 `cpu` 与前端映射一致）。规格第 8.3 节写的 `fault_type` 含 `mem/oomkilled/net_delay/net_loss/mq_block/disk`，与 M2.5 已发布口径冲突——**以 M2.5 已发布并落库的口径为准**，在 tasks 里记一笔，留给 M5 评测时统一（评测类别本来就把 net_delay/net_loss 归为 network）。
- **费用控制：沿用 DeepSeek 官方价目表 + 空闲/高峰双档。** 从旧 `llm_client.py` 迁入 `estimate_cost`，用 SDK 返回的真实 `usage`（含 prompt_cache_hit/miss）计算；单任务累计费用超过 `llm.maxBudgetYuanPerRun`（默认 0.08）即停止并降级。理由：用户长期约定「每一轮大模型调用先给费用估算上限，接近上限即停」。
- **密钥读取顺序：进程环境变量 → `.env` 文件。** `.env` 路径默认 `D:/item/ops-agent/.env`（与旧 Agent 一致，可用 `llm.envFile` 覆盖），密钥名 `DEEPSEEK_API_KEY`（可用 `llm.apiKeyEnv` 覆盖）；若配置里 `llm.apiKey` 已填则优先用配置（config/user.project.json 已被 gitignore）。理由：兼顾旧的 `.env` 惯例与现有配置模板的字段，且永远不打印值。
- **循环终止条件**：模型不再返回 `tool_calls`（正常出结论）；达到 `agent.maxRounds`（默认 5 轮工具调用，每轮可含多个 tool_call）；累计费用超上限；输出契约校验失败无法补全。后三种写明确原因到报告 `source_note` 与任务 `error`。
- **上下文标签隔离**：上下文只由事故字段（标题、服务、时间、严重级别、原始告警的 alert_name/值/阈值）、告警与工具观察拼装；**绝不读取**样本目录的 `label.json`、`experiment.log` 中的注入行（与旧 `context_builder.py` 的自检词表一致）。提供 `check_no_leak(text)` 并在发起第一次模型调用前执行，命中即任务失败并写错误。理由：规格 10.3 与 AGENTS.md 的硬约束。
- **证据编号**：证据账本沿用 M2.5 的 `E01…`（支持）/`X1…`（排除）/`N1…`（未获取）。Python 产出的 `evidence` 每条带 `supports` 字段（`support`/`rule_out`/`not_obtained`），Java 落库时按此拆分到 `evidence` 表与报告 JSON 列。理由：M2.5 的 `DiagnosisArtifactService.ledger()` 已按 `supports` 分派，不能让 M3 另起口径。
- **步骤写入时机**：每轮工具调用完成即写一条 `diagnosis_step`（`origin=agent`、`round` 从 1 递增、`tool` 为工具名、`summary` 为观察摘要、`evidence_refs` 为当轮证据编号），而不是等任务结束批量回写。理由：M4 的时间线要逐步回放，且中途失败时已完成步骤仍可查。

## Risks / Trade-offs

- [LLM 调用花钱且不可预测] → 单任务预算上限 0.08 元、`maxRounds` 默认 5；先在本地用 mock LLM 跑通循环与契约，再用真实 key 跑 1 个事故验证，联调前给费用估算。
- [工具网关让 Python 依赖 Java 可达] → 工具调用失败会变成工具文本错误回传给模型；Java 不可达时循环仍能收敛（模型依据已有观察出结论或降级），任务不会挂死。
- [内部回调接口暴露公网] → 一次性令牌校验；控制台只监听本机（8888→8088），v1 不对外暴露 `/api/internal/**`（README 注明）。
- [一次性令牌存在 `external_ref` 明文] → 风险有限（令牌用后即废、无其它权限）；后续可改为存哈希。
- [证据数量可能膨胀] → 工具结果单条截断上限（字符数），证据按工具调用记录，`maxRounds` 限制总轮数。
- [seed 里的历史报告与本轮 Agent 产出可能字段不一致] → 两者都走同一 `diagnosis_report` 结构与 `DiagnosisArtifactService` 装配；M3 的 Agent 产物自然遵循 M2.5 口径。

## Migration Plan

1. Python 侧新增模块并扩展 `/diagnose`；不依赖数据库。
2. Java 侧新增编排服务、工具网关与内部回调；`POST /api/incidents/{id}/diagnoses` 改走编排。
3. 启动三端，对事故 9003（NEW，无报告）提交 `method=agent` 诊断，验证任务→Python→步骤→报告→事故 COMPLETED 全链路。
4. 回滚：恢复 `IncidentController.createTask` 的旧实现并删新接口即可；已有表结构与历史数据不受影响。

## Open Questions

- 无。`confidence` 的取值口径与规格 8.3 的数值型不一致，已在 Decisions 里锁定以 M2.5 已发布口径为准，并在 tasks 记录供 M5 统一。
