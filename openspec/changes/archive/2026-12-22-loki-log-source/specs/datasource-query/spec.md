# datasource-query Specification

## ADDED Requirements

### Requirement: Loki 日志检索
系统 SHALL 通过 Loki HTTP API `GET /loki/api/v1/query_range` 执行日志检索：将服务名映射为 `<serviceLabel>="<service>"` 流选择器（可附加 `extraSelector`），将非空关键字合并为不区分大小写、任一关键字命中的行过滤条件，按请求时间窗口查询并按时间倒序取最新结果，再按时间正序返回不超过 `limit` 条日志。未提供时间窗口时 MUST 使用以当前时间结束、回看 1 小时的默认窗口。结果 MUST 返回统一的 `LogHit` 结构并标注 `source=loki`、`mock=false`；超过上限时 MUST 标注截断；HTTP 非 200 或响应解析失败时 MUST 返回可读错误且不泄露令牌。连通性探测 MUST 请求 `/ready` 并返回可用性与耗时。可选配置 `tenant` MUST 作为 `X-Scope-OrgID` 请求头发送，`bearerToken` MUST 作为 `Authorization: Bearer` 请求头发送。

#### Scenario: 按服务、关键字与时间窗检索
- **WHEN** 以服务 `order-service`、关键字 `timeout` 与指定时间窗查询 Loki
- **THEN** 请求 `query_range` 的 LogQL 含服务选择器与关键字行过滤，返回窗口内命中日志且 `source=loki`、`mock=false`

#### Scenario: 多关键字任一命中
- **WHEN** 提供多个关键字
- **THEN** 命中任一字面关键字的不区分大小写日志行被返回

#### Scenario: 超出上限保留最新并标注截断
- **WHEN** 时间窗内命中数超过 `limit` 且结果为按时间倒序获取
- **THEN** 仅返回最新 `limit` 条、按时间正序排列，并标注 `truncated=true`

#### Scenario: 缺少服务名或地址返回可读错误
- **WHEN** 请求缺少合法服务名，或连接器未配置 `baseUrl`
- **THEN** 返回失败结果与可读错误信息，不发起外部请求

#### Scenario: Loki 返回错误时保留可读原因且不泄露令牌
- **WHEN** Loki 返回非 200 或 `status != success`
- **THEN** 返回包含状态或错误信息的失败结果，且消息中不包含配置的 `bearerToken`

#### Scenario: 租户与令牌请求头传递
- **WHEN** 连接器配置了 `tenant` 与 `bearerToken`
- **THEN** 探测与查询请求分别携带 `X-Scope-OrgID` 与 `Authorization: Bearer <token>` 请求头

#### Scenario: 探活请求 ready
- **WHEN** 对 Loki 适配器执行连通性探测
- **THEN** 调用 `GET {baseUrl}/ready`，200 返回可用与耗时，非 200 或不可达返回不可用与可读原因
