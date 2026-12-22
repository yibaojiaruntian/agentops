# connector-registry Specification (delta)

## ADDED Requirements

### Requirement: 查询期应用服务标签映射
系统 SHALL 在执行适配器查询前，按当前组织、适配器类型与规范服务名解析标签映射，并把结果作为本次调用的不可变上下文快照的一部分传入适配器。适配器 MUST 在有映射时按映射构造查询选择器；**无映射时 MUST 保持既有默认口径与查询行为不变**。映射 MUST 只作用于标签选择器构造，MUST NOT 改变能力、路由、实例解析或失败不回退语义。映射解析结果 MUST 写入查询溯源。

#### Scenario: 有映射时按映射构造选择器
- **WHEN** `order-service` 在 `prometheus` 适配器配置了 `app=order` 映射并查询指标
- **THEN** 下发的查询选择器使用 `app="order"`，溯源记录实际应用的标签

#### Scenario: 无映射时行为不变
- **WHEN** 某服务没有配置任何映射
- **THEN** 下发的查询与变更前逐字一致（Prometheus 仍按 `service` 标签、Loki 仍按 `serviceLabel`），溯源的实际应用标签为空

#### Scenario: 映射不改变路由与实例解析
- **WHEN** 配置了标签映射且能力路由绑定到具体实例
- **THEN** 仍然使用绑定的实例与其配置快照，映射只影响选择器

### Requirement: 上下文携带标签映射快照
`ConnectorContext` SHALL 携带本次调用的标签映射快照（不可变），使在途查询使用开始时的映射、后续映射变更只影响下一次调用。适配器 MUST NOT 自行读取映射存储；映射 MUST 由服务层解析后随上下文传入。

#### Scenario: 在途查询使用旧映射
- **WHEN** 一次查询正在执行时修改了该服务的标签映射
- **THEN** 在途查询仍使用开始时的映射快照，下一次查询使用新映射
