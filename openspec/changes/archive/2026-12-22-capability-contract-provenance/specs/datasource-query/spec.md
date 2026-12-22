# datasource-query Specification (delta)

## ADDED Requirements

### Requirement: 能力清单与载荷契约
系统 SHALL 定义 7 项数据源能力：`metrics.query`、`logs.search`、`trace.query`、`service.state`、`deploy.history`、`alerts.query`、`service.topology`。每项能力 MUST 有明确的返回载荷：`metrics.query` → 时序列表；`logs.search` → 日志命中列表与命中计数；`trace.query` → 调用链条目；`service.state` → 服务状态条目；`deploy.history` → 部署条目；`alerts.query` → 活动告警条目（含指纹、告警名、服务、级别、状态、开始时间、摘要与标签）；`service.topology` → 拓扑节点与依赖边。统一结果信封 MUST 同时保留既有字段（`source`、`mock`、`series`、`logs`、`traces`、`serviceStates`、`deployments`、`matchCount`、`truncated`、`error`），新增载荷字段 MUST 只做加法，既有调用方与返回形状 MUST NOT 被破坏。

#### Scenario: 查询告警能力返回告警条目
- **WHEN** 请求 `alerts.query` 能力
- **THEN** 返回活动告警条目列表（每条含指纹、告警名、服务、级别、状态、开始时间与摘要），信封的既有字段保持存在

#### Scenario: 查询拓扑能力返回节点与边
- **WHEN** 请求 `service.topology` 能力
- **THEN** 返回拓扑节点与依赖边列表，信封的既有字段保持存在

#### Scenario: 既有能力返回形状不变
- **WHEN** 请求 `metrics.query` 或 `logs.search`
- **THEN** 返回的既有字段（时序 / 日志与命中计数）与变更前一致，新增字段不影响既有解析

### Requirement: 查询溯源（provenance）
系统 SHALL 在每次数据源查询结果中附带溯源信息：实际使用的适配器类型、连接器实例 ID 与实例名、环境标识、下发的查询描述、生效的时间窗与是否由后端补齐默认窗口、是否截断、是否部分失败与原因、执行耗时与取数时间。溯源信息 MUST NOT 包含任何连接器配置值或密钥。适配器 MUST NOT 返回伪造成真实数据的溯源。

#### Scenario: 按实例路由查询时溯源指向该实例
- **WHEN** 当前组织某能力路由绑定到 `instance:<id>` 并执行查询
- **THEN** 结果的溯源包含该实例的 ID、实例名与环境，且适配器类型与来源一致

#### Scenario: 适配器类型或 auto 路由溯源指向默认实例
- **WHEN** 路由为适配器类型或 `auto` 并执行查询
- **THEN** 溯源包含解析到的默认实例 ID、实例名与环境

#### Scenario: 溯源不含配置值与密钥
- **WHEN** 连接器配置含密钥值并执行查询
- **THEN** 溯源中的查询描述、时间窗与其它字段都不包含该密钥值或配置值

#### Scenario: 时间窗补齐被标注
- **WHEN** 请求未提供时间窗而适配器使用默认回看窗口
- **THEN** 溯源记录生效的时间窗并标注该窗口由后端补齐

### Requirement: 部分失败的如实标注
系统 SHALL 在组合能力（同一查询依赖多个数据源）部分子查询失败时，如实标注结果 `partial=true` 并给出原因，同时保留已成功获取的数据；MUST NOT 因部分失败而丢弃全部数据，也 MUST NOT 把部分失败伪装为完全成功。

#### Scenario: 服务状态部分指标获取失败
- **WHEN** 服务状态查询的容器事实成功但指标子查询失败
- **THEN** 返回容器事实数据并标注 `partial=true` 与失败原因

#### Scenario: 全部子查询成功不标部分失败
- **WHEN** 组合查询的所有子查询均成功
- **THEN** 结果不标注部分失败

### Requirement: 未接真实源能力的显式占位
系统 SHALL 在 `alerts.query` 与 `service.topology` 尚无真实适配器时提供骨架适配器返回占位结构，并 MUST 显式标注 `mock=true`；骨架适配器 MUST 以低于一切真实适配器的优先级参与 `auto` 路由，MUST NOT 在存在真实适配器时被选中，MUST NOT 伪造真实告警或真实拓扑数据。

#### Scenario: 无真实告警源时返回占位
- **WHEN** 请求 `alerts.query` 且该能力没有真实适配器
- **THEN** 返回 `mock=true` 的占位告警条目，不伪造真实告警

#### Scenario: 无真实拓扑源时返回空拓扑
- **WHEN** 请求 `service.topology` 且该能力没有真实适配器
- **THEN** 返回 `mock=true` 的空节点与边结构，不伪造真实拓扑
