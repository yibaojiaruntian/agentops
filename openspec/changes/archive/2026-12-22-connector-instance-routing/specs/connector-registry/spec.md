# connector-registry Specification

## ADDED Requirements

### Requirement: 连接器实例模型与多实例创建
系统 SHALL 在连接器记录中显式保存适配器类型（`adapter_type`）与环境标识（`environment`，缺省 `default`），并允许同一组织内存在多个共享同一适配器类型但名称/环境不同的连接器实例。内置连接器同步 MUST 为当前组织创建或更新带显式 `adapter_type` 的默认实例，MUST NOT 覆盖已有实例的用户配置、状态与环境。连接器视图 MUST 返回显式 `adapterType` 与 `environment`，且 MUST NOT 返回配置值或密钥。系统 SHALL 提供管理员接口 `POST /api/connectors` 创建连接器实例：名称在当前组织内 MUST 唯一，适配器类型 MUST 已注册，环境缺省为 `default`，未提供配置时 MUST 使用对应适配器的默认配置模板，配置提供时 MUST 校验为合法 JSON 对象；非管理员 MUST 被拒绝。

#### Scenario: 同一组织创建第二个适配器实例
- **WHEN** 管理员在当前组织以名称「Loki 预发」、适配器类型 `loki`、环境 `staging` 创建实例
- **THEN** 创建成功且返回的视图包含 `adapterType=loki`、`environment=staging`，与内置「Loki 日志」并存，两者配置互不影响

#### Scenario: 创建实例校验与权限
- **WHEN** 管理员以已存在名称、未注册适配器或非法 JSON 配置创建实例
- **THEN** 返回参数校验错误且不写入数据库
- **AND WHEN** 非管理员调用创建接口
- **THEN** 返回 403 且不创建实例

### Requirement: 实例路由与实例级预检
系统 SHALL 支持将能力路由绑定到连接器实例目标 `instance:<connectorId>`，同时保留适配器类型（解析为该类型默认实例）与 `auto` 两种既有目标。路由查询接口 `GET /api/connectors/routes` MUST 保留 `routes` 与 `available` 字段，并新增每能力可用实例列表 `instances`（含实例 ID、目标值、名称、适配器类型、环境、连接器状态、是否默认实例）；默认实例的目标值 MUST 为适配器类型以兼容既有路由值，非默认实例 MUST 为 `instance:<connectorId>`。路由修改接口 `PUT /api/connectors/routes` 接受 `auto`、适配器类型或 `instance:<connectorId>`：实例 MUST 属于当前组织、其适配器已注册且支持该能力，否则返回参数校验错误且路由不变。查询、探活与切换预检 MUST 按目标实例的不可变配置快照执行；`auto` MUST 按真实适配器优先级使用各适配器的默认实例，失败返回真实错误，MUST NOT 静默回退其他实例、其他组织或 Mock；显式实例不存在或执行失败 MUST 返回可读错误且不换源。预检接口的目标可为适配器类型或 `instance:<connectorId>`，响应目标信息 MUST 包含实例 ID 与环境。

前端连接器页 MUST 为管理员提供「新增实例」入口并在创建成功后刷新连接器与路由；路由矩阵 MUST 展示实例选项（至少含实例名称、环境与适配器类型），并在选择后继续走预检弹窗与确认切换流程；预检弹窗 MUST 展示目标实例名称/环境/适配器类型；非管理员 MUST 保持只读，既有预检阻断、接口失败与切换失败保持原路由的行为 MUST 保持不变。

#### Scenario: 路由绑定实例并按实例配置查询
- **WHEN** 管理员将当前组织 `logs.search` 路由设为某组织内 Loki 实例的 `instance:<id>` 并查询日志
- **THEN** 查询使用该实例的配置上下文与 `connectorId` 执行，其他组织或同组织另一个 Loki 实例的配置不会被使用；服务重启后路由仍保持

#### Scenario: 跨组织或不存在实例被拒绝
- **WHEN** 修改路由时指定不存在或属于其他组织的实例 ID
- **THEN** 返回参数校验错误，原路由保持不变

#### Scenario: 实例路由预检与切换
- **WHEN** 管理员在前端路由矩阵选择某个实例选项
- **THEN** 前端先调用预检接口并展示目标实例信息与当前/目标试查对比，仅 `switchable=true` 确认后才提交 `PUT /api/connectors/routes`；阻断或失败时保持原路由

#### Scenario: 既有路由值兼容
- **WHEN** 既有数据库或客户端继续使用适配器类型值（如 `loki`）或 `auto`
- **THEN** 路由读取、切换、查询与预检行为与之前兼容，适配器类型解析到当前组织的默认实例
