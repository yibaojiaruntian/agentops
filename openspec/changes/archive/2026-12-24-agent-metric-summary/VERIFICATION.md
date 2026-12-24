# Verification: 指标工具摘要优先保留有效序列

日期：2026-12-24

## 变更内容

- `apps/agent/src/agentops_agent/tools.py`：新增 `_series_magnitude`；`_summarize_metrics` 先摘要全部序列，再按幅度降序稳定排序取前 5（全零排后），新增 `omittedSeriesCount`。
- `apps/agent/tests/test_tool_summary.py`：新增零值序列不挤掉高延迟序列、全零序列保持原顺序两个用例。

## 测试（先 RED 后 GREEN）

### RED

`pytest tests/test_tool_summary.py -q`：2 failed，6 passed —— 两个新用例均在 `data['omittedSeriesCount']` 处 `KeyError`。

### GREEN

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| Python 定向 | `uv run pytest tests/test_tool_summary.py -q` | 8 passed |
| Ruff | `uv run ruff check .` | All checks passed |
| Python 全量 | `uv run pytest -q` | 122 passed |

## 真实产物核对（事故 9018）

- 重启 Python 8000（`/health` UP）后，通过 8088 诊断接口对已恢复事故 9018（task 14）提交真实诊断：
  - 报告 9209：`verdict=likely`、`confidence=moderate`、`root_cause_service=gateway-service`、`fault_type=network`、`cost=0.022203` 元、`durationMs=22039`；
  - 13 条步骤、23 条证据（报告 evidence 7 / ruled_out 5 / not_obtained 3），摘要指向 gateway 与下游之间调用链路延迟（gateway p95/p99 峰值 822ms，product-service 处理 1ms）；
  - 第 1 轮步骤 9373 的观察中可见 `seriesCount=15, omittedSeriesCount=10`，前序列为 `max=0.822083584` 的 `quantile=0.95` 序列，高延迟证据已进入模型上下文。
- 对比：修复前同一故障的第一次诊断（事故 9017 / report 9208，cost 0.020204 元）因摘要只展示前 5 条全零 404 序列，模型用尽 5 轮后弃权；修复后第 4 轮结束输出结论。两次合计费用 0.042407 元。
- 浏览器实检与截图见工作区 `e2e_evidence_20261224/`（事故 9018 概览、诊断结论、步骤时间线）。
