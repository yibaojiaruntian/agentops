# Design: 诊断提示词注入服务端时间与事故时间窗

## Context

- 时间窗的真实注入点在 Java 工具网关 `AgentToolController.resolveTimeWindow`：模型显式 `start/end` 时标 `timeRangeSource=model` 并优先；缺失且 `X-Incident-Id` 有效时按 `[started_at - pre, min(resolved_at ?? now, started_at + maxWindow) + post]` 计算并标 `timeRangeSource=incident`，默认 `pre=post=60s`、`maxWindow=600s`，配置来自 `agent.timeWindow.*`。
- 诊断 payload 目前只带 `incident.started_at`（`DiagnosisRunService.buildPayload`），没有 `resolved_at`。
- Python 上下文构建 `context.build_messages(incident, alerts)` 输出 `SYSTEM_PROMPT`（静态常量）+ 用户消息；`tests/test_prompt_contract.py` 直接断言常量含停止条件与枚举。
- 事故 9014 实测：模型自行传 `end` 到未来被 400 拒绝，再自行传 `start/end` 覆盖了事故时间窗导致日志/调用链查空。

## Goals / Non-Goals

**Goals:**

- 服务端（而不是模型）掌握当前时间与事故时间窗，并把两者与「留空由后端注入」的约定写进系统提示词。
- 已解决事故的窗口截断口径与 Java 工具网关一致。
- 缺失/非法 `started_at` 时安全降级，不抛异常。

**Non-Goals:**

- 不实现终端提交工具、轮次预算提示、loop guard、`_summarize_alerts` 字段修复（优先级 2/3）。
- 不改变 Java 工具网关的时间窗计算与校验语义。

## Decisions

### 1. 时间上下文由 Python 在每次诊断开始时计算

提示词属于 Agent 层职责，且无需扩展负载结构；为让 Python 与网关同口径，仅给 payload 补 `resolved_at`（加法式）。备选（否决）：由 Java 预渲染提示词片段塞进 payload——把提示词职责泄漏到控制面，且后续调整提示词要改 Java 与测试。

### 2. 公式与网关保持一致

`start = started_at - pre`，`anchor_end = resolved_at ?? now`，`requested_end = anchor_end + post`，`max_end = started_at + max_window`；`anchor_end > max_end` 时 `effective_end = max_end + post`、`clamped=true`、`clamp_reason=max_window`。窗口使用本地时间（与 Java `LocalDateTime` 一致）。

### 3. SYSTEM_PROMPT 常量保持不变

`build_messages` 把动态时间块追加在常量之后，`SYSTEM_PROMPT` 仍是基础提示词：既有契约测试与「停止条件/枚举」断言不受影响，单测可直接注入 `now` 固定时间。

### 4. 解析容错

接受 `T`/空格分隔与带偏移（`Z`/`+08:00`）的 ISO 时间，带偏移按本机时区归一为本地时间；`started_at` 缺失或非法时仍注入当前时间与「时间窗不可用、仍需留空 start/end」的约定，不抛异常。

### 5. 工具 schema 描述同步

`start/end` 参数说明改为「建议留空，由后端按事故时间窗注入」，与系统提示词一致；不改参数签名与默认值。
