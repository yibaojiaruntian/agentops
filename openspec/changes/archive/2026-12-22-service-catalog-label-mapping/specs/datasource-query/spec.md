# datasource-query Specification (delta)

## ADDED Requirements

### Requirement: 溯源记录实际应用的标签
系统 SHALL 在查询溯源中记录本次查询实际应用的服务标签键值（`labelsApplied`）：有映射时 MUST 为换算后的实际标签，无映射时 MUST 为空。溯源 MUST 同时包含换算后的查询描述，使"规范服务名 → 实际下发标签"可追溯。

#### Scenario: 有映射时溯源显示实际标签
- **WHEN** 某服务配置了标签映射并执行查询
- **THEN** 溯源的 `labelsApplied` 含实际下发的标签键值，`query` 体现换算后的选择器

#### Scenario: 无映射时溯源标签为空
- **WHEN** 某服务没有标签映射并执行查询
- **THEN** 溯源的 `labelsApplied` 为空，`query` 与变更前一致

### Requirement: 服务拓扑能力返回真实拓扑
`service.topology` 能力 SHALL 在存在受管拓扑版本时返回真实拓扑数据（`mock=false`），载荷为拓扑节点与依赖边；仅当没有任何真实适配器时 MUST 才返回 `mock=true` 的占位结构。返回的拓扑节点 MUST 为 active 节点，依赖边 MUST 两端均为 active。

#### Scenario: 拓扑能力返回真实数据
- **WHEN** 请求 `service.topology` 且组织存在受管拓扑版本
- **THEN** 返回 active 节点与两端 active 的边，`mock=false`

#### Scenario: 拓扑能力与受管版本一致
- **WHEN** 受管拓扑切到新版本
- **THEN** 再次请求 `service.topology` 返回新版本的节点与边
