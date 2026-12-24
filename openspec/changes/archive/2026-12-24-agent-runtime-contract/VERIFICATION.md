# Verification: 补齐 Agent 运行时契约

## 1. OpenSpec 校验

- `openspec validate agent-runtime-contract --strict` 通过。

## 2. Python 测试与静态检查（先测后改）

- RED：新增测试 12 failed / 46 passed（缺少 submit_conclusion、requestedWindow、SOP、salvage、字典字段与 400 引导）。
- GREEN：
  - `ruff check .`：All checks passed。
  - `pytest -q`：**134 passed**。
- 覆盖用例：
  - `test_tools.py`：submit_conclusion 注册与枚举 schema；告警摘要保留 metric/value/threshold/scale/endsAt；网关 400 提示时间参数留空。
  - `test_time_context.py`：requestedWindow 与 effectiveWindow 同时渲染、显式时间参数说明理由、build_messages 轮次预算。
  - `test_prompt_contract.py`：SOP、submit_conclusion、预留 1 轮、连续 3/5 轮提醒说明。
  - `test_evidence_ledger.py`：Ledger.salvage 保留证据/排除/未获取。
  - `test_loop.py`：submit_conclusion 合法即结束；非法提交 3 次内兜底；最后一轮 tools=None；连续空/错软提醒（3）与硬提醒（5）并强制提交；轮次耗尽弃权保留工具证据。

## 3. Java 配置测试

- `mvn -q test` 全量通过（396 用例，0 failures），含新增 `ProjectConfigTest.readsAgentMaxRoundsWithDefaultEight`。
- `agent.maxRounds` 默认值模板/ProjectConfig/DiagnosisRunService 统一为 8。

## 4. 服务健康

- Python 8000 重启后 `GET /health` 返回 `status=UP, llmConfigured=true`。
- 说明：SSH 隧道在验证期间因远程连接重置退出，未影响本轮代码与单测；实时批量验证前会重启并改用全路径保活。
