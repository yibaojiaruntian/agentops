# datasource-query Specification

## Purpose
定义 AgentOps 数据源查询契约：指标时序查询与日志关键字检索的统一入参与返回结构、Mock 源的显式标注、时间窗口与结果截断规则，使诊断链路能以一致的方式获取证据而不必了解各数据源的差异。

## Requirements

### Requirement: 指标时序查询
系统 SHALL 提供按服务、指标名与时间窗口查询指标时序的能力，返回每个时序的标签集合与数据点（时间戳与数值）；查询结果 MUST 标注来源连接器与是否真实数据。

#### Scenario: 查询指定服务的指标
- **WHEN** 查询某服务在给定时间窗口内的指标
- **THEN** 返回该服务的时序列表，每条含标签与数据点

#### Scenario: 缺少指标名被拒绝
- **WHEN** 未提供指标名发起查询
- **THEN** 返回参数校验错误，不发起数据源调用

#### Scenario: 时间窗口非法被拒绝
- **WHEN** 结束时间早于开始时间
- **THEN** 返回参数校验错误

### Requirement: 指标查询结果标注真实性
系统 SHALL 在指标查询结果中标注该结果是否来自真实数据源；当使用未接入真实源的适配器时，MUST 标注为 Mock。

#### Scenario: 未接入源返回 Mock 标注
- **WHEN** 对一个仅有骨架实现的适配器发起指标查询
- **THEN** 返回结果中标注该数据为 Mock

### Requirement: 日志关键字检索
系统 SHALL 提供按服务、关键字与时间窗口检索日志的能力，返回匹配日志行与命中计数；关键字为空时 MUST 限定返回行数以避免一次返回整个日志文件。

#### Scenario: 关键字命中
- **WHEN** 用关键字检索某服务的日志
- **THEN** 返回匹配行与命中计数

#### Scenario: 无关键字时按上限截断
- **WHEN** 不提供关键字检索日志
- **THEN** 返回受上限约束的日志行，不返回整个文件

#### Scenario: 服务不存在
- **WHEN** 检索一个不存在的服务日志
- **THEN** 返回空结果与零命中计数，不返回错误

### Requirement: 查询结果截断
系统 SHALL 对单次查询返回的结果量设上限并在结果中标注是否被截断；超出上限时 MUST 保留前 N 条并标明已截断。

#### Scenario: 结果被截断时标注
- **WHEN** 查询返回的结果数量超过上限
- **THEN** 结果中标注已截断且实际条数不超过上限

### Requirement: 调用链与服务状态查询
系统 SHALL 提供调用链与服务状态的查询入口；未接入真实数据源时，MUST 返回 Mock 结构并显式标注，不返回伪造的真实数据。

#### Scenario: 调用链查询
- **WHEN** 按服务查询调用链
- **THEN** 返回调用链条目，含 span 数量、耗时与是否含错误

#### Scenario: 服务状态查询
- **WHEN** 查询某服务的运行状态
- **THEN** 返回状态、重启次数与资源占用信息，或标注为 Mock 的占位结构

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
