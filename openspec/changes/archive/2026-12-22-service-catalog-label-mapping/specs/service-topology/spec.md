# service-topology Specification (delta)

## ADDED Requirements

### Requirement: 服务目录（从受管拓扑节点派生）
系统 SHALL 提供只读服务目录接口 `GET /api/service-catalog`，从当前组织受管拓扑最新版本的 **active 节点**派生服务条目；每条 MUST 含规范服务名、显示名、kind、来源、是否锁定、首次与最近发现时间，并携带该目录来源的拓扑版本号与版本来源。系统 MUST NOT 为服务目录新建独立服务表或第二份服务名单，服务身份 MUST 以受管拓扑节点为唯一真相源。目录条目 MUST 附该服务已有的标签映射摘要。

#### Scenario: 目录来自当前拓扑版本
- **WHEN** 当前组织存在受管拓扑版本并调用服务目录接口
- **THEN** 返回 active 节点派生的服务条目，并携带该版本号与来源

#### Scenario: 非活跃节点不出现在目录
- **WHEN** 某节点已被同步标记 active=false
- **THEN** 该服务不出现在目录条目中

#### Scenario: 无拓扑版本时不伪造目录
- **WHEN** 当前组织没有任何受管拓扑版本
- **THEN** 返回空目录并给出可读说明，不返回伪造服务

### Requirement: 服务标签映射
系统 SHALL 持久化"规范服务名 → 适配器标签"的映射（`org_id + service_name + adapter_type + label_key → label_value`），唯一键 MUST 为四列组合以支持同一服务在同一适配器下的多个标签。系统 SHALL 提供读取、保存（upsert）与删除接口：保存与删除 MUST 校验服务名、适配器类型与标签键值合法性（标签键 MUST 为合法标签名，标签值 MUST 非空且不含引号、换行或反斜杠），非法输入 MUST 返回参数校验错误；跨组织记录 MUST 按不存在处理。保存与删除 MUST NOT 生成新的拓扑版本。

#### Scenario: 同一服务同一适配器的多个标签
- **WHEN** 为 `order-service` 的 `kubernetes` 适配器保存 `namespace=prod` 与 `app=order` 两条映射
- **THEN** 两条映射均被保存，读取时按该服务与该适配器一并返回

#### Scenario: 非法标签被拒绝
- **WHEN** 保存标签键名非法（如含空格或引号）或标签值含引号/换行
- **THEN** 返回参数校验错误且不写入数据库

#### Scenario: 映射变更不影响拓扑版本
- **WHEN** 保存或删除某服务的标签映射
- **THEN** 受管拓扑的当前版本号与历史版本列表保持不变

#### Scenario: 跨组织映射不可访问
- **WHEN** 当前组织请求删除属于其他组织的映射记录
- **THEN** 按不存在处理并返回可读错误

### Requirement: service.topology 使用受管拓扑版本
`service.topology` 能力 SHALL 由读取受管拓扑版本的适配器提供真实数据（`mock=false`）：返回该版本中 active 节点与两端均 active 的依赖边，溯源 MUST 携带版本号与版本来源。系统 MUST NOT 在该能力已注册真实适配器时继续使用骨架占位；组织没有可用拓扑版本时 MUST 返回可读错误，MUST NOT 返回伪造拓扑。

#### Scenario: 真实适配器返回拓扑
- **WHEN** 请求 `service.topology` 且当前组织存在受管拓扑版本
- **THEN** 返回 active 节点与两端 active 的边，`mock=false`，溯源含版本号与来源

#### Scenario: 无版本时返回可读错误
- **WHEN** 请求 `service.topology` 但当前组织没有可用拓扑版本
- **THEN** 返回可读错误，不返回 mock=true 的伪造拓扑

#### Scenario: auto 优先真实源
- **WHEN** 能力路由为 `auto` 且 `service.topology` 已注册真实适配器
- **THEN** 使用真实适配器，不使用骨架占位
