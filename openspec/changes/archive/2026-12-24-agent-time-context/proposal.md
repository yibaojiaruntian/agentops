# Proposal: 诊断提示词注入服务端时间与事故时间窗

## Why

真实端到端诊断（事故 9014）暴露：模型不知道当前时间，也不知道工具网关会自动注入事故时间窗。第 1 轮模型把 `end` 猜成未来时刻被网关以 400「结束时间晚于当前时间超过 60 秒」拒绝；第 2 轮自行填了一个早于事故开始时间的 `start/end`（显式时间窗优先），日志与调用链全部查空；随后 3 轮逐个服务翻指标直到轮数耗尽，最终弃权。

- `apps/agent/src/agentops_agent/context.py` 的 `SYSTEM_PROMPT` 是静态常量，不含当前时间、事故 `started_at/resolved_at` 与生效时间窗；
- 工具 schema 只说 `start/end`「可留空」，没有说明留空后后端会按事故时间窗注入；
- 诊断负载只带 `started_at`、不带 `resolved_at`，Python 侧无法复现 Java 工具网关「已解决事故按 `resolved_at` 锚定、按 `maxWindow` 截断」的规则。

## What Changes

- **诊断负载补 `resolved_at`**：`DiagnosisRunService.buildPayload` 的事故对象增加 `resolved_at`（未解决事故为 `null`），加法式扩展，不改既有字段。
- **时间上下文注入系统提示词**：Python 构建 messages 时按服务端当前时间、事故 `started_at/resolved_at` 与 `agent.timeWindow.*` 配置计算事故生效时间窗（与 Java 工具网关同一公式），把「当前时间、事故开始/结束时间、生效时间窗、截断说明」与「时间参数约定」追加到 system 消息；`SYSTEM_PROMPT` 常量保留为基础提示词。
- **时间参数约定**：明确告诉模型调用 `query_metrics`/`query_logs`/`get_trace` 时把 `start/end` 留空（不传），由后端自动注入事故时间窗；`query_alerts` 无需传时间；不要自行猜测当前时间或事故日期，只有需要窗口外时段时才显式传入且不得晚于当前时间 60 秒以上。工具 schema 的 `start/end` 描述同步改为「建议留空，由后端按事故时间窗注入」。
- **诊断任务读取时间窗配置**：`diagnose_api._run_task` 读取 `agent.timeWindow.{preMarginSeconds,postMarginSeconds,maxWindowSeconds}` 并传给 `context.build_messages`。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `agent-tool-loop`：新增「时间上下文注入」要求（服务端当前时间、事故生效时间窗与时间参数约定写入系统提示词）。
- `diagnosis-orchestration`：新增「诊断负载包含事故时间字段」要求（事故对象带 `started_at` 与 `resolved_at`）。
