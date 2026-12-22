# connector-registry Specification (delta)

## ADDED Requirements

### Requirement: 能力清单与骨架适配器注册
系统 SHALL 支持 7 项能力（`metrics.query`、`logs.search`、`trace.query`、`service.state`、`deploy.history`、`alerts.query`、`service.topology`）的路由与注册表检索。能力清单扩展后，系统 MUST 为当前组织缺失的新能力补齐默认路由（`auto`），且 MUST NOT 覆盖已有路由（含用户显式修改）。未接入真实源的能力 SHALL 由骨架适配器提供，骨架适配器 MUST 声明 `mock()=true` 与低于真实适配器的优先级。

#### Scenario: 能力清单扩展后补齐新能力路由
- **WHEN** 组织已有 5 项能力的路由，系统升级到 7 项能力
- **THEN** 为 `alerts.query` 与 `service.topology` 补齐 `auto` 路由，既有 5 项路由值不变

#### Scenario: 骨架适配器按能力检索可见
- **WHEN** 按 `alerts.query` 或 `service.topology` 检索适配器
- **THEN** 返回对应的骨架适配器（`mock=true`）

#### Scenario: auto 优先真实适配器
- **WHEN** 某能力同时存在真实适配器与骨架适配器且路由为 `auto`
- **THEN** 使用真实适配器，骨架适配器不被选中

### Requirement: 适配器可公开查询描述
系统 SHALL 允许适配器提供可公开的查询描述（下发的查询语句、选择器或命令摘要），用于结果溯源；该描述 MUST 只含查询条件，MUST NOT 含任何连接器配置值或密钥。适配器未提供描述时 MUST 返回空描述，不影响查询执行。

#### Scenario: 指标适配器提供 PromQL 描述
- **WHEN** 对 Prometheus 适配器执行查询
- **THEN** 溯源中的查询描述是该次下发的 PromQL 语句，不含 `baseUrl` 或令牌

#### Scenario: 未提供描述时不影响执行
- **WHEN** 适配器未实现查询描述
- **THEN** 查询照常执行，溯源中的查询描述为空
