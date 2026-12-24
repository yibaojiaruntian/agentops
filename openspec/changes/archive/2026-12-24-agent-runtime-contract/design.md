# Design: 补齐 Agent 运行时契约

## Context

- `loop.run_loop` 当前：`rounds >= max_rounds` 直接返回 `_abstain_report`，其 evidence/ruled_out/not_obtained 固定为空数组；没有终端提交工具、没有重试、没有 loop guard。
- `context.render_time_context` 已有服务端当前时间、事故开始/结束时间与 effectiveWindow，但没有 requestedWindow；SYSTEM_PROMPT 只有一句停止条件。
- `tools._summarize_alerts` 只保留 fingerprint/alertName/service/severity/status/startsAt/summary。
- `maxRounds` 在模板、ProjectConfig、DiagnosisRunService、Python diagnose_api/loop 多处默认 5。

## Goals / Non-Goals

**Goals:**

- 任何正常终止路径都能产出结构化结论或带证据的 inconclusive 报告。
- 模型有机会在轮次耗尽前被引导提交，并在提交校验失败时修正最多 2 次。
- 连续无效工具结果会触发提醒并最终强制提交。

**Non-Goals:**

- 不修改输出契约的枚举集合与数据库字段（raw_fault_type 由后续评测变更处理）。
- 不调整工具网关的时间窗算法与数据源适配器。
- 不改变成本的单任务上限语义（0.08 元仍为默认预算上限）。

## Decisions

### 1. `submit_conclusion` 注册为终端工具，但由 loop 拦截

在 `tools.py` 注册同名工具（参数 schema 含 verdict/confidence/fault_type 枚举、必填字段），在 `tool_registry` 提供终端工具标记。`loop` 在执行工具前检查该名称：不调用数据源，直接 `contract.validate_and_normalize(args)`；无错误则补齐 ledger 并返回；有错误则回填 tool 错误消息，累计校验失败次数，达到 2 次重试后写兜底 inconclusive。

### 2. 轮次语义：最后一轮用于强制提交

`max_rounds` 为模型调用轮次预算。当剩余轮次只剩 1 轮（`rounds >= max_rounds - 1`）或触发硬守卫时，进入强制提交模式：调用模型时 `tools=None`，并追加「禁止再调用工具，只输出 JSON 结论」的指令。解析失败或契约校验失败时，把错误作为用户消息回给模型修正，最多重试 2 次；仍失败则返回原因包含轮数信息的弃权报告。

### 3. 连续空/错判定与提醒

每轮执行完所有工具后判断：所有工具观察均为错误（以 `Error` 开头或 JSON 带 error）或空结果（已知数据数组为空且计数为 0）时，连续计数 +1，否则清零。计数到 3 追加软提醒；到 5 设置硬守卫并追加硬提醒，下一轮强制提交。提醒以 user 角色消息写入 conversation，不影响已产生步骤。

### 4. 弃权报告从账本抢救

`Ledger.salvage()` 返回证据列表、排除项（supports=rule_out）与未获取项（supports=not_obtained）。`_abstain_report` 使用它们填充 evidence/ruled_out/not_obtained，并保留 ledger 明细。所有因轮次上限、预算上限、校验重试失败、标签泄漏导致的弃权路径都走该函数。

### 5. 提示词与配置

SYSTEM_PROMPT 增加 SOP 与停止条件、轮次预算与至少预留 1 轮提交、连续空错提醒说明；`build_messages` 接收 `max_rounds` 参数并渲染实际数字。`config/project.template.json`、`ProjectConfig`、`DiagnosisRunService`、`diagnose_api`、`loop` 默认 maxRounds 统一为 8。
