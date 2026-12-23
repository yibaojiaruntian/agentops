# service-topology Specification

## Purpose
定义受管服务拓扑的持久化版本快照、节点与依赖边维护、服务器部署发现同步、查询与回滚接口以及前端服务拓扑管理页契约，使事故拓扑与告警漏斗脱离样本时间窗依赖。

## Requirements

### Requirement: 受管拓扑版本与人工维护
系统 SHALL 将服务拓扑持久化为不可变版本，每个版本 MUST 包含 `versionNo`、`effectiveFrom`、`source`（`seed` / `manual` / `deploy_sync` / `rollback`）、可选 `note`、服务节点与依赖边。节点 MUST 包含 `serviceName`、可选 `displayName`、`kind`（`business` / `middleware` / `external`）、`source`（`seed` / `manual` / `discovered`）、`locked`、`active`；边 MUST 包含 `fromService`、`toService`、`source`（`seed` / `manual` / `trace`）、`locked`。用户保存人工编辑时 MUST 校验服务名合法且唯一、至少一个节点、边端点存在于节点集合、禁止自环与重复边，并生成新版本；系统 MUST 在没有任何版本时初始化实验床 6 个业务服务与已知依赖边的种子版本。按事故查询时 MUST 取 `effectiveFrom <= incident.startedAt` 的最新版本，若事故早于全部版本则取最早版本；回滚 MUST 复制目标版本内容生成新版本。

#### Scenario: 首次启动初始化种子拓扑
- **WHEN** 系统中不存在任何拓扑版本且执行初始化
- **THEN** 写入版本 1（source=seed），包含 gateway/user/product/order/payment/notify 六个业务节点与已知依赖边

#### Scenario: 人工保存生成新版本
- **WHEN** 用户提交合法的节点与边草稿并保存
- **THEN** 系统生成版本号递增、source=manual、effectiveFrom 为当前时间的新版本，旧版本保持不变

#### Scenario: 非法拓扑被拒绝
- **WHEN** 提交空节点、重复服务名、未知端点的边、自环或重复边
- **THEN** 返回 40001 参数错误，不生成新版本

#### Scenario: 按事故时间选择版本
- **WHEN** 查询某事故的拓扑且存在多个生效版本
- **THEN** 选择 effectiveFrom 不晚于事故 startedAt 的最新版本；事故早于所有版本时选择最早版本

#### Scenario: 回滚历史版本
- **WHEN** 对历史版本执行回滚
- **THEN** 系统复制该版本节点与边生成新的 rollback 版本，并将当前拓扑切换到新版本

### Requirement: 服务器部署发现与同步
控制面 SHALL 通过可配置的只读 SSH 命令发现服务器上运行的容器作为服务清单，过滤配置的中间件名称后与最新拓扑版本合并：新发现服务 MUST 作为 `source=discovered`、`active=true`、`locked=false` 的节点加入；已有 `source` 非 `manual` 且未锁定的节点若不在本次发现列表中 MUST 标记 `active=false`；`source=manual` 或 `locked=true` 的节点 MUST NOT 被自动下线；已有依赖边 MUST 保留。只有结构发生变化时才生成 `source=deploy_sync` 新版本；无变化时仅更新同步状态。系统 SHALL 支持每 60 秒定时轮询与手动同步，并记录最近一次同步的尝试时间、成功时间、状态与消息；同步失败 MUST NOT 影响控制台其他功能，手动同步失败 MUST 返回可读错误。

#### Scenario: 发现新服务自动加入
- **WHEN** 服务器发现列表包含当前拓扑中不存在的服务
- **THEN** 系统生成新版本并新增 active 的 discovered 节点

#### Scenario: 服务下线标记 inactive
- **WHEN** 非手动且未锁定的节点连续不再出现在服务器发现列表
- **THEN** 同步将其标记 active=false，并保留历史版本与边

#### Scenario: 手动或锁定节点不被自动下线
- **WHEN** 手动节点或 locked 节点不在服务器发现列表
- **THEN** 同步保持其 active 状态不变

#### Scenario: 部署无变化不生成新版本
- **WHEN** 本次发现的节点集合与 active 状态与最新版本一致
- **THEN** 不生成新拓扑版本，仅更新同步时间为成功

#### Scenario: 同步失败记录状态
- **WHEN** SSH 发现命令超时、退出码非 0 或配置停用
- **THEN** 记录 last_status=failed 与可读消息，保留现有拓扑版本，不中断其他服务

### Requirement: 拓扑管理接口与前端页面
系统 SHALL 提供 `GET /api/topology/current`、`PUT /api/topology/current`、`GET /api/topology/versions`、`POST /api/topology/sync`、`POST /api/topology/versions/{id}/rollback` 接口，并通过统一信封返回；前端 MUST 提供「服务拓扑」管理页，展示当前版本与同步状态，支持节点/边增删改、保存新版本、触发服务器部署同步、查看历史版本与回滚，并覆盖加载态、错误态与空态。

#### Scenario: 查询当前拓扑与同步状态
- **WHEN** 调用 GET /api/topology/current
- **THEN** 返回当前版本（含节点与边）及最近一次同步状态

#### Scenario: 前端编辑并保存
- **WHEN** 用户在服务拓扑页新增/删除节点或边并点击保存
- **THEN** 前端调用 PUT /api/topology/current，成功后刷新当前版本与历史列表

#### Scenario: 前端同步与回滚
- **WHEN** 用户点击同步服务器部署或恢复历史版本
- **THEN** 前端分别调用 POST /api/topology/sync 或 rollback 接口，并展示结果与刷新拓扑

### Requirement: 事故拓扑与漏斗使用受管拓扑
事故拓扑查询 MUST 以受管拓扑版本为来源，仅输出 active 节点及两端均 active 的边，并叠加根因 / 直接下游受影响 / 告警线索 / 健康状态；样本调用链不再作为拓扑可用性的先决条件。告警漏斗的下游剥离 MUST 使用事故生效版本中根因服务的直接下游边。

#### Scenario: 无样本时仍可展示拓扑
- **WHEN** 事故没有匹配的 traces.json 样本但系统存在受管拓扑版本
- **THEN** 事故拓扑返回 available=true、节点与依赖边，并携带版本号/来源/生效时间

#### Scenario: 拓扑叠加根因与下游
- **WHEN** 事故有诊断报告且根因服务在受管拓扑中
- **THEN** 根因节点标为 root，其直接下游标为 affected，有告警的节点标为 suspect，其余 active 节点标为 healthy

#### Scenario: 漏斗基于受管拓扑剥离下游
- **WHEN** 根因的直接下游服务在事故同簇告警中出现
- **THEN** 该告警按受管拓扑边被判为次生剥离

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

### Requirement: 外部候选拓扑导入
系统 SHALL 支持外部拓扑源提交候选（节点清单与依赖边清单），候选 MUST 保存为待确认状态并保留来源、备注与原始载荷；导入时 MUST 校验服务名合法且唯一、边端点存在于候选节点、禁止自环与重复边，非法输入 MUST 返回参数校验错误且不保存候选。候选 MUST 按组织隔离。

#### Scenario: 导入合法候选
- **WHEN** 管理员提交一份包含节点与依赖边的外部候选（来源 `kubernetes`）
- **THEN** 候选以待确认状态保存，返回候选与与当前版本的差异

#### Scenario: 非法候选被拒绝
- **WHEN** 候选包含非法服务名、重复节点、未知端点的边或自环
- **THEN** 返回参数校验错误，不保存候选

### Requirement: 候选与当前版本的差异计算
系统 SHALL 以当前组织最新受管拓扑版本为基线计算候选差异，差异 MUST 区分：新增节点、可恢复节点（基线存在但非活跃）、可下线节点、属性变化节点、受保护不可自动下线节点、新增依赖边、保留的现有依赖边。保护规则 MUST 与既有部署同步一致：基线中 `locked=true` 或 `source=manual` 的节点 MUST 归入受保护组且不可被候选下线；基线存在而候选未包含的依赖边 MUST 归入保留组，不自动删除。

#### Scenario: 差异分组
- **WHEN** 候选包含新服务、缺少一个普通活跃服务且缺少一条现有依赖边
- **THEN** 差异分别列出新增节点、可下线节点与保留的现有边

#### Scenario: 受保护节点不能自动下线
- **WHEN** 候选未包含一个 `locked=true` 或 `source=manual` 的活跃节点
- **THEN** 该节点进入受保护组，确认应用时不得将其下线

### Requirement: 候选差异确认与应用
系统 SHALL 支持对候选执行确认应用：按用户的按组开关与排除清单合并差异并生成新的受管拓扑版本（`source=candidate`），记录候选状态为已应用并关联新版本；接受的新增节点与新边 MUST 以 `source=external` 写入；接受的下线仅作用于可下线组，受保护组 MUST 跳过；既有依赖边 MUST 保留。确认请求 MUST 支持排除指定节点与依赖边。无可应用变更时 MUST 返回参数校验错误且不生成版本；已应用或已丢弃的候选再次确认或丢弃 MUST 返回参数校验错误。候选 SHALL 支持丢弃（状态置为已丢弃）。

#### Scenario: 确认后生成新版本
- **WHEN** 管理员确认应用候选并接受新增节点
- **THEN** 生成新的 `source=candidate` 版本，新节点以 `source=external` 写入且活跃，候选状态为已应用并关联该版本

#### Scenario: 排除与开关生效
- **WHEN** 用户排除某个新增节点或关闭新增边开关后确认
- **THEN** 被排除的项不进入新版本，其余按选择应用

#### Scenario: 无变化拒绝确认
- **WHEN** 所有组都未接受或差异为空时确认
- **THEN** 返回参数校验错误且不生成新版本，候选保持待确认

#### Scenario: 终态候选不可重复操作
- **WHEN** 对已应用或已丢弃的候选再次确认或丢弃
- **THEN** 返回参数校验错误

#### Scenario: 丢弃候选
- **WHEN** 管理员丢弃一个待确认候选
- **THEN** 候选状态变为已丢弃，不生成新版本
