# connector-registry Specification

## ADDED Requirements

### Requirement: 数据源路由切换预检与试查对比
系统 SHALL 提供管理员可调用的只读预检接口 `POST /api/connectors/routes/preflight`，在不持久化修改路由、不修改连接器状态与配置的前提下，对指定能力与目标路由执行：解析目标适配器与同组织连接器配置、对目标适配器执行连通性探测、并使用同一示例请求分别对当前路由与目标路由执行小样本试查，返回可对比的摘要（数据源、Mock 标记、是否成功、错误、条目数、命中数、是否截断、耗时）以及 `switchable` 与 `blockingReason`。示例请求字段（service/metric/keywords/limit）MUST 可选，缺省使用受控的小样本默认值；非法能力或目标适配器 MUST 返回参数校验错误；非管理员 MUST 被拒绝；响应 MUST NOT 包含连接器配置值或密钥。目标适配器 MUST 在已配置、连通性探测可用且试查无错误时才判定为可切换。

预检接口 MUST NOT 改变既有显式路由失败不静默回退的语义。前端连接器页在管理员选择新路由时 MUST 先展示预检与试查对比，仅当 `switchable=true` 时允许确认切换，确认后才调用 `PUT /api/connectors/routes`；预检失败、预检接口失败或切换接口失败时 MUST 保持原路由不变、MUST NOT 乐观更新界面路由，并展示可读错误与重试/取消入口；切换成功后才更新界面并给出成功反馈。

#### Scenario: 预检通过并展示试查对比
- **WHEN** 管理员在路由矩阵把 `logs.search` 从 `ssh-log` 选择为 `loki`，且目标连接器已配置、探测可用、试查无错误
- **THEN** 前端先调用 `POST /api/connectors/routes/preflight`，展示目标探测结果和当前/目标同一请求的试查对比，不立即提交路由切换；点击“确认切换”后才提交 `PUT /api/connectors/routes`

#### Scenario: 预检阻断不切换
- **WHEN** 目标数据源探测失败或试查返回错误
- **THEN** 预检返回 `switchable=false` 与可读 `blockingReason`，前端禁用“确认切换”，不提交 `PUT /api/connectors/routes`，原路由保持不变

#### Scenario: 预检接口失败可重试
- **WHEN** 预检接口返回错误或响应格式异常
- **THEN** 前端展示可读错误与“重试预检”入口，不提交切换，原路由保持不变

#### Scenario: 切换失败保持原路由
- **WHEN** 预检通过但 `PUT /api/connectors/routes` 返回失败
- **THEN** 后端路由保持原值，前端不更新本地路由并展示失败原因

#### Scenario: 预检只读且按组织与权限隔离
- **WHEN** 管理员对当前组织调用预检接口（包括会失败的预检）
- **THEN** `connector_route` 与 `connector` 的状态、配置均不被修改，响应不含配置值或密钥；非管理员调用返回 403，且仅能看到路由矩阵不能切换

#### Scenario: 缺省示例参数安全受控
- **WHEN** 请求未提供示例字段
- **THEN** 使用默认 `service=product-service`、`metrics.query` 默认 `metric=process_cpu_usage`、`limit=3`（上限受控）执行当前/目标试查并返回实际示例参数
