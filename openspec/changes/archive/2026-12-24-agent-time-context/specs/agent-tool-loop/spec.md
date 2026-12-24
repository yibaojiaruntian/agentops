# agent-tool-loop Specification (delta)

## ADDED Requirements

### Requirement: 时间上下文注入
诊断引擎构建初始上下文时 SHALL 把服务端当前时间、事故开始/结束时间与事故生效时间窗写入系统提示词，并明确时间参数约定：调用带 `start/end` 的时间类工具（`query_metrics`、`query_logs`、`get_trace`）时默认留空由 Java 工具网关注入事故时间窗，`query_alerts` 无需传时间；系统 MUST NOT 要求模型自行推算当前时间或事故日期。事故生效时间窗 MUST 与工具网关同口径：`[started_at - preMarginSeconds, min(resolved_at 或当前时间, started_at + maxWindowSeconds) + postMarginSeconds]`，窗口被 `maxWindowSeconds` 截断时 MUST 在提示词中说明截断与 `clampReason=max_window`；未解决事故 MUST 说明结束时间以当前时间锚定。

#### Scenario: 注入当前时间与事故时间窗
- **WHEN** 诊断事故 `started_at=2026-12-24 17:55:18`、未解决，服务端当前时间为 `2026-12-24 17:58:12`，默认时间窗配置 `pre=60s/post=60s/max=600s`
- **THEN** 系统提示词包含当前时间 `2026-12-24 17:58:12`、事故开始时间与生效时间窗 `2026-12-24 17:54:18 ~ 2026-12-24 17:59:12`

#### Scenario: 已解决事故按 resolved_at 锚定结束时间
- **WHEN** 事故 `started_at=2026-12-24 17:55:18`、`resolved_at=2026-12-24 17:57:00`，服务端当前时间为 `2026-12-24 18:30:00`
- **THEN** 系统提示词中的生效时间窗结束时间为 `2026-12-24 17:58:00`（`resolved_at + postMarginSeconds`）

#### Scenario: 超过最大时间窗时截断并说明
- **WHEN** 事故 `started_at=2026-12-24 17:55:18`、`resolved_at=2026-12-24 18:20:00`
- **THEN** 系统提示词中的生效时间窗结束时间为 `2026-12-24 18:06:18`（`started_at + maxWindowSeconds + postMarginSeconds`），并说明已按 `max_window` 截断

#### Scenario: 明确时间参数留空由后端注入
- **WHEN** 诊断引擎构建系统提示词
- **THEN** 提示词要求模型调用 `query_metrics`、`query_logs`、`get_trace` 时不要传 `start/end`（留空），由后端自动注入事故生效时间窗，并禁止自行猜测当前时间或事故日期

#### Scenario: 缺少开始时间时安全降级
- **WHEN** 事故负载缺少 `started_at` 或其格式非法
- **THEN** 诊断引擎仍正常构建上下文，注入当前时间并说明事故生效时间窗不可用，不抛异常
