# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `agent-tool-loop`、`diagnosis-orchestration` 规格 delta，运行 `openspec validate agent-time-context --strict` 通过

## 2. Java 诊断负载补 resolved_at（先测后改）

- [x] 2.1 在 `DiagnosisRunServiceTest` 新增用例：已解决事故派发负载的事故对象含 `started_at` 与 `resolved_at`；运行定向测试观察失败
- [x] 2.2 `DiagnosisRunService.buildPayload` 写入 `resolved_at`（为空写 `null`）；运行定向测试通过

## 3. Python 时间上下文注入（先测后改）

- [x] 3.1 新增 `tests/test_time_context.py`：当前时间与生效时间窗注入、已解决事故锚定、`max_window` 截断说明、留空约定、缺 `started_at` 降级、自定义边距、ISO 解析、`time_window_settings` 读取；运行 pytest 观察失败
- [x] 3.2 在 `tests/test_run_task_steps.py` 新增用例：`_run_task` 把带时间上下文的 messages 交给循环；运行观察失败
- [x] 3.3 `context.py` 新增 `parse_time` / `resolve_effective_window` / `render_time_context`，`build_messages` 追加动态时间块；`diagnose_api.py` 新增 `time_window_settings` 并接线；`tools.py` 的 `start/end` 描述更新；定向 pytest 通过

## 4. 门禁与真实产物核对

- [x] 4.1 运行 Python `ruff check .` 与 `pytest -q` 全量通过
- [x] 4.2 运行 Java `mvn -q test` 全量通过
- [x] 4.3 用真实事故 9014 的字段离线渲染一次系统提示词（不调用大模型），核对输出含当前时间、事故时间窗与留空约定；写入 `VERIFICATION.md`
- [x] 4.4 `openspec validate --all --strict` 通过，归档变更并提交（一个 change 一次提交）
