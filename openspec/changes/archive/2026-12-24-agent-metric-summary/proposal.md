# Proposal: 指标工具摘要优先保留有效序列

## Why

真实故障注入 E2E（事故 9017，gateway-service 注入 400ms 网络延迟）中，模型调用 `query_metrics` 查询 `http_server_requests_seconds` 返回 15 条序列，但摘要工具只取前 5 条且不排序，前 5 条全是值为 0 的 404 序列；真正包含延迟升高的 `/api/product/1` 序列被截断在上下文之外。模型只能看到 CPU 正常、日志/trace 有 407~819ms 耗时，最终用尽 5 轮后弃权（`达到最大工具调用轮数（5 轮），未能得出结论`）。

## What Changes

- `_summarize_metrics` 先对全部序列生成摘要，再按数值幅度（|max| 或 |min| 较大者）从大到小稳定排序，取前 5 条；全零序列排到最后。
- 摘要新增 `omittedSeriesCount` 字段，明确告知还有多少条序列未展示。
- 更新 `tests/test_tool_summary.py` 用例；更新 `agent-tool-loop` 规格。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `agent-tool-loop`：新增「指标摘要优先保留有效序列」要求。
