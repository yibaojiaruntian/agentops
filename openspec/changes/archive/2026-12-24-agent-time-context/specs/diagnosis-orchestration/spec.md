# diagnosis-orchestration Specification (delta)

## ADDED Requirements

### Requirement: 诊断负载包含事故时间字段
系统构造派发给诊断引擎的事故负载时 SHALL 包含事故 `started_at` 与 `resolved_at`（未解决事故为 `null`），使诊断引擎能按与工具网关相同的口径计算事故生效时间窗；时间字段 MUST 使用服务器本地时间的 ISO 字符串，MUST NOT 省略 `resolved_at` 键。

#### Scenario: 已解决事故负载包含 resolved_at
- **WHEN** 事故 `started_at=2026-12-16 13:21:17`、`resolved_at=2026-12-16 13:25:07` 提交诊断
- **THEN** 派发给诊断引擎的负载中事故对象包含 `started_at=2026-12-16T13:21:17` 与 `resolved_at=2026-12-16T13:25:07`

#### Scenario: 未解决事故 resolved_at 为 null
- **WHEN** 未解决事故提交诊断
- **THEN** 派发给诊断引擎的负载中事故对象包含 `resolved_at` 键且值为 `null`
