# Proposal: 补齐 Agent 运行时契约（终端提交、轮次守卫、SOP 与兜底证据）

## Why

真实 E2E 的第一次诊断（事故 9017）达到 5 轮工具调用后直接弃权，报告里的 evidence / ruled_out / not_obtained 全为空；即使已有工具观察，也无法在弃权时留下证据。第二轮（9018）虽命中，但提示词缺少诊断 SOP、轮次预算与停止条件，loop 没有连续空/错守卫，也没有显式终端提交工具与校验重试。另外，`query_alerts` 摘要丢弃 metric/value/threshold/scale/endsAt，网关 400 错误没有引导模型把时间参数留空，系统提示词未显式给出 requestedWindow，maxRounds 默认仍为 5。

## What Changes

- **终端提交工具 submit_conclusion**：注册带完整 schema（必填字段、枚举）的终端工具；loop 拦截它作为最终结论提交。校验失败把错误回给模型，最多重试 2 次，仍失败写兜底 inconclusive（弃权）并注明原因。
- **最后一轮禁用工具强制提交**：当剩余轮次只剩提交轮（`maxRounds` 的最后一轮）或触发硬守卫时，以 `tools=None` 强制模型输出 JSON 结论；解析/校验失败最多修正重试 2 次。
- **轮次与 loop guard**：默认 `agent.maxRounds` 5 → 8（可配置）；提示词写清轮次预算与至少预留 1 轮提交。连续 3 轮工具结果为空/错误插入软提醒，连续 5 轮插入硬提醒并强制提交。
- **诊断 SOP 与停止条件**：系统提示词加入「告警症状 → 服务状态/部署/拓扑 → 指标/日志/调用链验证排除 → 足够即提交」的流程与停止条件。
- **时间上下文补 requestedWindow**：系统提示词同时给出 requestedWindow 与 effectiveWindow，并明确 start/end 默认留空由 Java 网关注入，显式传入需说明理由。
- **告警摘要与错误引导**：`_summarize_alerts` 保留 metric/value/threshold/scale/endsAt；工具网关返回 400 时附时间参数留空指引。
- **弃权报告抢救证据**：`_abstain_report` 从证据账本抢救已有证据、排除项与未获取项，输出结构化 inconclusive，不再置空。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `agent-tool-loop`：新增终端提交、强制提交与重试、连续空错守卫、SOP/轮次预算、弃权证据抢救、请求窗口与摘要字段要求。
- `diagnosis-orchestration`：新增 Agent 最大轮次默认 8 且透传给引擎的配置要求。
