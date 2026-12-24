# Verification: 诊断提示词注入服务端时间与事故时间窗

日期：2026-12-24

## 变更内容

- `DiagnosisRunService.buildPayload`：事故负载新增 `resolved_at`（未解决事故写 `null`）。
- `context.py`：新增 `parse_time` / `resolve_effective_window` / `render_time_context`；`build_messages` 把「服务端当前时间 + 事故开始/结束时间 + 生效时间窗 + 时间参数约定」追加到 system 消息；`SYSTEM_PROMPT` 常量保持为基础提示词。
- `diagnose_api.py`：新增 `time_window_settings(cfg)` 读取 `agent.timeWindow.*` 并传给 `build_messages`。
- `tools.py`：`query_metrics` / `query_logs` / `get_trace` 的 `start/end` 参数描述改为「建议留空，由后端按事故时间窗注入」。

## 测试（先 RED 后 GREEN）

### RED

- Python：`tests/test_time_context.py` 收集失败（`ImportError: cannot import name 'parse_time'`）；`test_run_task_steps.py` 新用例未执行。
- Java：`mvn -q test -Dtest=DiagnosisRunServiceTest` 9 个用例 2 个失败 —— `payloadIncludesIncidentStartedAtAndResolvedAt` 期望 `2026-12-16T13:25:07` 实得 `null`；`payloadIncludesNullResolvedAtForUnresolvedIncident` 期望键存在实得缺失。

### GREEN（定向 → 全量）

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| Python 定向 | `uv run pytest tests/test_time_context.py tests/test_run_task_steps.py tests/test_context.py tests/test_prompt_contract.py tests/test_diagnose_api.py tests/test_tools.py -q` | 42 passed |
| Python 全量 | `uv run pytest -q` | 120 passed |
| Ruff | `uv run ruff check .` | All checks passed |
| Java 定向 | `mvn -q test -Dtest=DiagnosisRunServiceTest` | 9 tests passed |
| Java 全量 | `mvn -q test` | 见下方环境说明，临时停止 `ops-loki` 后 `MVN_EXIT=0`（388 tests） |
| OpenSpec | `openspec validate --all --strict` | 见收尾记录 |

**Java 全量环境说明**：首次全量 388 tests / 1 failure：`ConnectorServiceTest.connectTriggersProbeAndUpdatesStatus` 期望连接器状态 `disconnected`，实得 `connected`。该用例注释写明「测试环境未运行本地 Loki」，实测本机 `ops-loki`（13100）`/ready` 返回 200，属环境前提不符、与本次改动无关。`docker stop ops-loki` 后重跑 `mvn -q test` 得到 `MVN_EXIT=0`（388 个用例全过），随后 `docker start ops-loki` 恢复且 `/ready` 回到 200。前端未改动，未运行前端门禁。

## 真实产物核对（离线，不调用大模型）

- 从 MySQL 读取真实事故 9014：`gateway-service`、`started_at=2026-12-24T17:55:18`、`resolved_at=2026-12-24T17:55:43`、`status=COMPLETED`。
- 用本机 `user.project.json`（`preMarginSeconds=30`、`postMarginSeconds=30`）调用 `build_messages`，实际 system 消息尾部输出：

```
时间上下文（由服务端注入，权威；不要自行猜测或推算时间）：
- 当前时间（服务端本地）：2026-12-24 18:31:50（UTC+08:00）
- 事故开始时间：2026-12-24 17:55:18
- 事故结束时间：2026-12-24 17:55:43（已解决）
- 事故生效时间窗：2026-12-24 17:54:18 ~ 2026-12-24 17:56:43
- 时间窗口径：开始 = 事故开始时间 - 60 秒；结束 = 结束锚点 + 60 秒；结束锚点晚于「开始时间 + 600 秒」时按 max_window 截断。
- 时间参数约定：调用 query_metrics、query_logs、get_trace 时不要传 start/end（留空），后端会自动按事故生效时间窗注入；query_alerts 也无需传时间，后端同样按事故时间窗查询。不要自行猜测当前时间或事故日期；只有需要查看该时间窗之外时段时才显式传 start/end，且不得晚于当前时间 60 秒以上。
```

- 说明：`user.project.json` 覆盖了 `preMarginSeconds/postMarginSeconds=30`，所以窗口为 17:54:18 ~ 17:56:43；模板默认 60/60 的用例由单测覆盖。
- 未运行真实端到端大模型诊断（费用控制，需另行批准预算）。

## 已知限制

- Java `LocalDateTime.toString()` 在整秒为零时省略秒（如 `2026-12-16T13:25`），Python `parse_time` 兼容解析，不影响提示词显示。
- 提示词中的生效时间窗在诊断开始时计算一次；未解决事故的实际工具窗口由 Java 工具网关在每次调用时以当时 `now` 计算，提示词展示的是诊断开始时的口径。
- 本地 `ops-loki` 运行时 `ConnectorServiceTest.connectTriggersProbeAndUpdatesStatus` 会失败（该用例假设测试环境无本地 Loki），跑 Java 全量门禁前需临时停止本地 Loki。
