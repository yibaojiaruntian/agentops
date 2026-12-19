# datasource-query

## ADDED Requirements

### Requirement: 调用链、服务状态与部署历史的能力查询
系统 SHALL 在工具网关中支持调用链（`trace.query`）、服务状态（`service.state`）与部署历史（`deploy.history`）三类能力查询：调用链请求 MUST 支持按 `traceId` 或 `service` 查询并返回含 `traceId`、`service`、`spanCount`、`durationMs`、`hasError` 的条目；服务状态查询 MUST 返回含 `service`、`status`、`restartCount`、`cpuPercent`、`memoryMb` 的条目；部署历史查询 MUST 返回部署条目列表。无真实适配器支持时 MUST 返回空集合或占位条目并显式标注 `mock: true`，MUST NOT 返回伪造的真实数据。

#### Scenario: 服务状态查询返回 Mock 占位
- **WHEN** 通过网关请求服务状态查询且仅有骨架适配器
- **THEN** 返回含 `mock: true` 的服务状态条目

#### Scenario: 调用链查询携带 traceId
- **WHEN** 通过网关请求调用链查询并传入 `traceId`
- **THEN** 返回调用链条目列表与 `mock` 标注，不因缺少真实源而报错

#### Scenario: 部署历史查询返回列表
- **WHEN** 通过网关请求部署历史查询
- **THEN** 返回 `deployments` 列表与 `mock` 标注
