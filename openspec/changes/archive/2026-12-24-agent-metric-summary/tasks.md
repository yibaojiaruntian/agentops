# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `agent-tool-loop` 规格 delta，`openspec validate agent-metric-summary --strict` 通过

## 2. Python 指标摘要修复（先测后改）

- [x] 2.1 `tests/test_tool_summary.py` 新增用例：前 5 条全是 0 而后面有高延迟序列时，摘要保留高延迟序列并给出 `omittedSeriesCount`；运行定向 pytest 观察失败
- [x] 2.2 修改 `_summarize_metrics`：摘要全部序列后按幅度降序稳定取前 5，全零排后；运行定向 pytest 通过

## 3. 门禁与真实验证

- [x] 3.1 运行 `ruff check .` 与 `pytest -q` 全量通过（122 passed）
- [x] 3.2 重启 Python 引擎，用事故 9018 重跑真实诊断（预算 ≤0.08 元），核对报告含根因结论与费用；写入 `VERIFICATION.md`
- [x] 3.3 更新 README，`openspec validate --all --strict` 通过，归档并提交（一个 change 一次提交）
