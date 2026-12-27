# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `evaluation-framework` 规格 delta（`openspec validate fix-eval-log-leak --strict` 通过）

## 2. 修复（先测后改）

- [x] 2.1 先写失败测试：运维动作块被整块丢弃、`query_logs` 返回 not_obtained、泄漏自检命中 `docker exec`（4 red）
- [x] 2.2 `data_loader.redact_experiment_log` 增加运维动作块级丢弃与关键字兜底
- [x] 2.3 `offline_gateway._query_logs` 改为 not_obtained
- [x] 2.4 `context.check_no_leak` 泄漏词表补充 `docker exec` / `rabbitmqctl` / `执行:`
- [x] 2.5 `tools._summarize_logs` 保留 `notObtained` / `reason` / `note`（未获取标注不能在摘要后丢失）
- [x] 2.6 更新既有测试 `test_eval_runner.py` 的旧断言（离线日志语义变更）

## 3. 验证

- [x] 3.1 `pytest -q` 174 passed；`ruff check .` All checks passed
- [x] 3.2 `openspec validate --all --strict` 19 passed, 0 failed
- [x] 3.3 12 个新样本的上下文与离线工具输出复检：无运维动作、泄漏自检零命中、日志工具全部 not_obtained
- [x] 3.4 重跑阶段 A（llm + agent，R=3），首轮结果作废；有效轮 LLM 0.0886 元 / Agent 0.2236 元，结论与首轮一致
