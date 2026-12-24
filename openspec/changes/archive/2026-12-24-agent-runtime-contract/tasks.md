# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `agent-tool-loop`、`diagnosis-orchestration` 规格 delta，`openspec validate agent-runtime-contract --strict` 通过

## 2. Python 运行时契约（先测后改）

- [x] 2.1 新增/更新测试：`submit_conclusion` 注册与 schema、校验失败重试与兜底、最后一轮禁用工具强制提交、连续空错 3/5 提醒、弃权报告抢救证据、`_summarize_alerts` 字段、400 引导、requestedWindow 与提示词 SOP/轮次预算
- [x] 2.2 `tools.py`：注册 `submit_conclusion`；`_summarize_alerts` 保留 metric/value/threshold/scale/endsAt；网关 400 附带时间参数留空指引
- [x] 2.3 `context.py`：系统提示词 SOP/轮次预算/停止条件；时间上下文增加 requestedWindow；`build_messages` 透传 max_rounds
- [x] 2.4 `loop.py` + `evidence_ledger.py` + `tool_registry.py`：拦截终端提交；强制最终 JSON 轮；校验最多重试 2 次；连续空错软/硬提醒；`_abstain_report` 从账本抢救证据；默认 max_rounds 8
- [x] 2.5 `diagnose_api.py`、`config/project.template.json`、`ProjectConfig.java`、`DiagnosisRunService.java`：maxRounds 默认 8 透传
- [x] 2.6 运行 `ruff check .` 与 `pytest -q` 通过

## 3. 收尾

- [x] 3.1 重启 Python 8000 并验证健康；抽查一次离线 `run_loop` 测试或真实调用不产生回归
- [x] 3.2 运行 Java 相关测试（配置默认值变化）通过
- [x] 3.3 更新 README 与 `VERIFICATION.md`，`openspec validate --all --strict` 通过，归档并提交（一个 change 一次提交）
