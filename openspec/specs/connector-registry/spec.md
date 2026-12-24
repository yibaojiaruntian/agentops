# connector-registry Specification

## Purpose
定义 AgentOps 连接器注册表与适配器契约：适配器如何注册与被查找、按能力如何检索、连通性如何探测、配置如何读写，以及「新增一个数据源不改动调用方代码」这一架构行为，使后续 Agent 工具层可以统一地通过连接器取证。

## Requirements

### Requirement: 适配器契约
系统 SHALL 定义统一的连接器适配器契约，每个适配器 MUST 声明其类型标识、提供方、支持的能力集合，并能执行连通性探测；适配器 MUST 返回统一的探测结果（是否可用、错误原因、耗时）。适配器 MUST 以无状态方式实现，探测与执行 MUST 接收每次调用的不可变 `ConnectorContext`，MUST NOT 依赖共享单例中的组织/租户相关可变字段，MUST NOT 在运行时直接读取全局项目配置作为目标地址或凭证来源。

#### Scenario: 适配器声明能力
- **WHEN** 查询某个适配器的能力集合
- **THEN** 返回该适配器支持的能力标识列表

#### Scenario: 探测失败的适配器返回原因
- **WHEN** 对一个目标不可达的适配器执行连通性探测
- **THEN** 返回不可用状态与失败原因，不抛出未处理异常

#### Scenario: 同一适配器实例按调用上下文访问不同目标
- **WHEN** 用两个不同的 `ConnectorContext` 分别调用同一个适配器单例
- **THEN** 每次探测/查询只使用本次 context 中的配置目标，不保留上一次调用的目标或凭证

### Requirement: 连接器注册与查找
系统 SHALL 维护连接器注册表，支持按适配器类型查找、按提供方查找与按能力检索；注册表中存在多个同能力适配器时，查找结果 MUST 包含全部匹配项而非仅首个。

#### Scenario: 按能力检索
- **WHEN** 按「指标查询」能力检索
- **THEN** 返回所有支持该能力的适配器

#### Scenario: 按类型查找
- **WHEN** 按适配器类型查找
- **THEN** 返回该类型对应的适配器，不存在时返回空列表

### Requirement: 新增数据源不改动调用方
系统 SHALL 使数据源接入通过注册适配器完成，调用方仅依赖适配器契约；新增一个适配器后，既有调用方代码 MUST 无需修改即可使用新数据源。系统 SHALL 支持按能力配置数据源路由（适配器类型或 `auto`），并允许运行时切换路由；切换只改变被选适配器，MUST NOT 改变调用方的工具名、入参与统一返回信封。

#### Scenario: 注册新适配器后既有查询仍可用
- **WHEN** 注册一个此前不存在的新适配器
- **THEN** 既有按能力检索的查询同时返回新旧适配器，且既有调用方逻辑未发生变更

#### Scenario: 切换数据源路由后业务无感知
- **WHEN** 将某能力的路由从适配器 A 切换为适配器 B 后再次查询
- **THEN** 调用方仍使用同一接口与参数，返回统一结构，仅 `source` 等适配器信息随新数据源变化

### Requirement: 连接器配置读写
系统 SHALL 提供连接器配置的读取与保存能力；配置中的密钥字段 MUST NOT 在接口响应中原样返回，保存配置 MUST 校验其为合法 JSON。

#### Scenario: 保存并读回配置
- **WHEN** 保存某连接器的配置 JSON
- **THEN** 再次读取时返回该配置且更新时间被刷新

#### Scenario: 非法 JSON 被拒绝
- **WHEN** 保存格式非法的配置
- **THEN** 返回参数校验错误，配置保持原值

#### Scenario: 密钥字段被脱敏
- **WHEN** 读取含密钥字段的连接器配置
- **THEN** 密钥字段以掩码形式返回而非明文

### Requirement: 连接器卡片列表
系统 SHALL 提供连接器卡片列表接口，返回每个内置连接器的名称、类别、提供方、描述、状态与能力集合；状态 MUST 区分已连接、Mock 与未连接。

#### Scenario: 列出内置连接器
- **WHEN** 查询连接器列表
- **THEN** 返回全部内置连接器，每项含名称、类别、提供方、描述、状态与能力

#### Scenario: 列表按类别分组
- **WHEN** 前端按类别渲染连接器卡片
- **THEN** 每个连接器归属 Monitoring、Log、Incident、Orchestration、Code 或 Communication 之一

### Requirement: 连接器连接与断开
系统 SHALL 支持对连接器执行连接或断开操作，连接操作 MUST 触发真实连通性探测并据此更新状态；探测失败时连接器状态 MUST 变为未连接且记录失败原因。

#### Scenario: 连接成功
- **WHEN** 对一个目标可达的连接器执行连接
- **THEN** 状态变为已连接并记录探测耗时

#### Scenario: 连接失败
- **WHEN** 对一个目标不可达的连接器执行连接
- **THEN** 状态变为未连接并记录失败原因

### Requirement: 连接器路由与运行时切换
系统 SHALL 支持按组织（工作空间）为每个能力配置数据源路由并持久化：值为适配器类型时 MUST 只调用该组织配置的该适配器；值为 `auto` 时 MUST 在该组织已配置的连接器中按稳定优先级调用真实适配器，MUST NOT 选择或回退到 `mock=true` 的适配器，该能力没有可用真实适配器时 MUST 返回含可读错误的失败结果。系统 SHALL 提供查询与修改当前组织路由的接口，修改路由 MUST 校验能力已注册且目标适配器支持该能力；显式路由目标不存在、不支持或执行失败时 MUST 返回含错误信息的失败结果，MUST NOT 静默切换数据源或回退到 Mock。路由变更 MUST 只影响当前组织，并在重启后保持。

#### Scenario: 运行时切换真实数据源
- **WHEN** 通过路由接口将当前组织的 `logs.search` 从 `ssh-log` 切换为 `logfile` 并执行日志查询
- **THEN** 该组织查询使用 `logfile` 适配器并返回统一的日志结果结构

#### Scenario: 显式路由失败不静默降级
- **WHEN** 显式路由到某个真实适配器且该适配器执行失败
- **THEN** 返回失败错误，不调用其他适配器，也不返回 Mock 数据

#### Scenario: 仅无真实适配器时回退 Mock
- **WHEN** 某能力没有任何可用的真实适配器且路由为 `auto`
- **THEN** 返回含可读错误的失败结果，不调用 Mock 适配器、不返回 `mock=true` 占位

#### Scenario: 非法路由被拒绝
- **WHEN** 修改路由时指定未知能力、不存在的适配器类型或该适配器不支持的能力
- **THEN** 返回参数校验错误，路由保持不变

#### Scenario: 路由按组织隔离且持久化
- **WHEN** 组织 A 切换某能力路由后，组织 B 读取/查询同一能力，且服务重启后再次读取
- **THEN** 组织 B 的路由保持不变；组织 A 的路由在重启后仍为切换后的值

### Requirement: 连接器运行时上下文隔离
系统 SHALL 在每次连接器探测与查询时，按请求所属组织与该组织连接器实例配置构造不可变 `ConnectorContext`（含组织、连接器 ID、适配器类型与配置快照）并传入适配器。同一组织内的配置变更 MUST 在完成保存后对后续调用生效、MUST NOT 改变已在执行中的调用快照。适配器的配置读取、组合适配器依赖解析 MUST 使用同一组织上下文，MUST NOT 回退到其他组织或全局配置。上下文及其日志输出 MUST 对密钥字段脱敏。

#### Scenario: 顺序保存不同组织配置互不覆盖
- **WHEN** 组织 A 与组织 B 先后保存不同的数据源地址，再分别查询
- **THEN** 组织 A 的查询使用 A 保存的地址，组织 B 的查询使用 B 保存的地址

#### Scenario: 并发查询互不串扰
- **WHEN** 组织 A 与组织 B 使用不同配置同时并发调用同一适配器单例
- **THEN** 两个调用各自只使用所属组织的配置，不出现地址、凭证或结果交叉

#### Scenario: 进行中查询使用配置快照
- **WHEN** 组织 A 的一次查询正在执行时保存了新的连接器配置
- **THEN** 在途查询仍使用开始时的不可变配置快照，下一次查询使用新配置

#### Scenario: 上下文密钥脱敏
- **WHEN** 将含密钥字段的 `ConnectorContext` 转为字符串或适配器执行失败返回错误
- **THEN** 输出中不包含密钥明文

### Requirement: 连接器配置表单元数据
系统 SHALL 在连接器视图中返回每个内置适配器支持的配置字段元数据 `configSchema`，每个字段 MUST 包含键名、标签、输入类型、是否必填、是否密钥与可选的占位/帮助文本。密钥字段 MUST 由统一敏感键规则判断并标记为 `secret=true` 与密码输入类型；元数据 MUST NOT 包含任何配置值或密钥值。没有结构化配置字段的适配器 MUST 返回空字段列表。

#### Scenario: 内置适配器返回结构化字段
- **WHEN** 客户端读取 Prometheus、SSH 日志、日志文件或 Docker 适配器的连接器视图
- **THEN** 返回对应字段列表（如 `baseUrl`、`sshTarget`、`rootDir`），必填与密钥标记正确

#### Scenario: 密钥字段不回传配置值
- **WHEN** 连接器配置中包含密钥值并读取连接器视图
- **THEN** `configSchema` 中仅包含字段元数据，不包含该密钥值

### Requirement: 数据源路由切换界面
系统 SHALL 在前端连接器页提供当前组织各能力路由的查看与切换入口，展示能力、当前路由与可选适配器；有权限的管理员切换后 MUST 调用当前组织路由接口并持久化，非管理员 MUST 只能查看。切换结果 MUST 展示成功或可读失败信息，加载失败时提供重试。

#### Scenario: 管理员切换日志路由
- **WHEN** 管理员在连接器页把 `logs.search` 从 `ssh-log` 切换为 `logfile`
- **THEN** 界面提交 `PUT /api/connectors/routes` 并显示切换成功，当前选项变为 `logfile`

#### Scenario: 非管理员只读
- **WHEN** 非管理员打开连接器页
- **THEN** 可以看到当前路由，但切换控件不可用

### Requirement: 连接器目录信息架构
系统 SHALL 在前端连接器页按用户运维域组织连接器目录（指标监控、日志、调用链与运行状态、告警、发布与代码、通知、编排），并支持按关键字搜索与按领域筛选；目录 MUST 按“已连接”与“待接入”状态分区展示，卡片 MUST 展示领域/类别、状态、提供方、适配器类型与能力中文标签，同时保留连接、断开、配置操作。连接器列表为空时 MUST 保留“暂无连接器”空态与接入引导入口。

#### Scenario: 按领域筛选与搜索
- **WHEN** 用户在连接器页选择“日志”领域或输入提供方/能力关键字
- **THEN** 目录只展示匹配的连接器，并显示领域数量；清除筛选后恢复全部

#### Scenario: 状态分区
- **WHEN** 当前组织同时存在已连接与未连接/Mock 连接器
- **THEN** 目录分别展示“已连接”与“待接入”分区，卡片仍在各自分区内提供连接/断开/配置按钮

#### Scenario: 空态与无匹配结果
- **WHEN** 连接器列表为空
- **THEN** 页面显示“暂无连接器”与“查看接入引导/刷新”入口
- **AND WHEN** 列表非空但筛选无结果
- **THEN** 页面显示无匹配提示与清除筛选入口

### Requirement: 数据源路由能力矩阵
系统 SHALL 在连接器页顶部（连接器目录之前）展示当前组织各能力的数据源路由矩阵，每行 MUST 展示能力中文名与能力标识、当前路由选择器、可选数据源（含中文名与适配器类型，仅列出 `mock=false` 的真实源适配器与实例）、源类型（真实源）与就绪状态（可用/未连接/未接入/自动）。仅管理员可切换路由，非管理员 MUST 只读；切换成功或失败 MUST 给出可读反馈，切换交互与现有路由接口兼容。

#### Scenario: 矩阵展示真实源与模拟源
- **WHEN** 当前组织路由加载成功
- **THEN** 矩阵为每个能力展示当前路由与真实源就绪状态，可选数据源只含真实源、不出现 Mock 骨架适配器，且矩阵位于连接器目录上方

#### Scenario: 管理员切换路由
- **WHEN** 管理员在矩阵中把 `logs.search` 从 `ssh-log` 切换为 `logfile`
- **THEN** 提交 `PUT /api/connectors/routes` 并展示“已将日志检索切换为 logfile”，当前选项更新

#### Scenario: 非管理员只读
- **WHEN** 非管理员打开连接器页
- **THEN** 可以看到路由矩阵与当前状态，但切换控件不可用并提示只读

### Requirement: Loki 日志数据源连接器
系统 SHALL 内置提供方为 `Loki`、适配器类型为 `loki`、支持能力 `logs.search` 的真实连接器，并提供结构化配置字段元数据：`baseUrl`（必填）、`tenant`（可选）、`bearerToken`（可选密钥）、`serviceLabel`（可选，默认 `service`）与 `extraSelector`（可选附加标签选择器）。该连接器 MUST 可通过现有按组织路由机制被选择为 `logs.search` 的数据源，既有 `ssh-log` 适配器 MUST 保留为可显式切换的回退源。密钥字段 MUST 按统一敏感键规则脱敏，MUST NOT 出现在连接器视图的配置值、错误消息或日志中。

#### Scenario: 内置 Loki 连接器可被列出
- **WHEN** 客户端读取当前组织的连接器列表
- **THEN** 返回「Loki 日志」连接器，适配器类型为 `loki`、能力含 `logs.search`、配置 schema 含上述字段且 `bearerToken` 标记为密钥

#### Scenario: 按组织切换日志路由到 Loki
- **WHEN** 管理员将当前组织的 `logs.search` 路由从 `ssh-log` 切换为 `loki`
- **THEN** 路由持久化为 `loki`，日志查询返回 `source=loki`，其他组织路由不受影响

#### Scenario: Loki 密钥不泄露
- **WHEN** 连接器配置包含 `bearerToken` 并读取连接器视图或触发查询失败
- **THEN** 视图中该字段显示掩码 `***`，错误消息不包含令牌明文

### Requirement: Loki 日志采集链路
系统 SHALL 在控制面本地 Docker 运行 Loki，并在数据面仅部署一个只读轻量采集器采集 `/opt/cascade-fault-lab/logs` 下日志；采集器 MUST 以只读方式挂载日志目录、MUST NOT 修改业务服务或其日志配置，并 MUST 经仅绑定服务器 loopback 的 SSH 反向隧道将日志推送到控制面 Loki。采集器 MUST 启用本地缓冲以在隧道中断期间保留日志与读取位置；控制面未启动或隧道断开时，显式路由 `loki` 的查询 MUST 返回可读错误，MUST NOT 静默改用其他日志源。

#### Scenario: 采集器只读采集与断线续传
- **WHEN** 控制面到服务器隧道短暂中断后恢复
- **THEN** 采集器从磁盘缓冲续传到 Loki，不重扫全部历史日志且不修改业务服务配置

#### Scenario: 隧道仅绑定服务器 loopback
- **WHEN** 建立本地 Loki 的反向 SSH 隧道
- **THEN** 仅服务器 `127.0.0.1:3100` 可访问本机 Loki，公网接口不暴露该端口

#### Scenario: Loki 不可达时不静默回退
- **WHEN** 路由显式为 `loki` 且本机 Loki 不可达
- **THEN** 日志查询返回可读错误，不调用 `ssh-log` 或用 Mock 数据替代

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

### Requirement: 适配器可公开查询描述
系统 SHALL 允许适配器提供可公开的查询描述（下发的查询语句、选择器或命令摘要），用于结果溯源；该描述 MUST 只含查询条件，MUST NOT 含任何连接器配置值或密钥。适配器未提供描述时 MUST 返回空描述，不影响查询执行。

#### Scenario: 指标适配器提供 PromQL 描述
- **WHEN** 对 Prometheus 适配器执行查询
- **THEN** 溯源中的查询描述是该次下发的 PromQL 语句，不含 `baseUrl` 或令牌

#### Scenario: 未提供描述时不影响执行
- **WHEN** 适配器未实现查询描述
- **THEN** 查询照常执行，溯源中的查询描述为空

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

### Requirement: 能力清单与适配器注册
系统 SHALL 支持 7 项能力（`metrics.query`、`logs.search`、`trace.query`、`service.state`、`deploy.history`、`alerts.query`、`service.topology`）的路由与注册表检索。能力清单扩展后，系统 MUST 为当前组织缺失的新能力补齐默认路由（`auto`），且 MUST NOT 覆盖已有路由。每项能力 MUST 由真实适配器提供，系统 MUST NOT 注册 `mock=true` 的骨架适配器；路由的 `available` 与 `instances` 列表 MUST 过滤 `mock=true` 的适配器，`auto` MUST 只选择真实适配器。

#### Scenario: 能力清单扩展后补齐新能力路由
- **WHEN** 组织已有 5 项能力的路由，系统升级到 7 项能力
- **THEN** 为 `alerts.query` 与 `service.topology` 补齐 `auto` 路由，既有 5 项路由值不变

#### Scenario: 路由可选列表不含 Mock 适配器
- **WHEN** 读取当前组织路由视图的 `available` 与 `instances`
- **THEN** 只包含 `mock=false` 的真实适配器与实例，不包含骨架 Mock 适配器

#### Scenario: auto 只选择真实适配器
- **WHEN** 某能力路由为 `auto` 且存在真实适配器
- **THEN** 使用真实适配器；不存在可用真实适配器时返回可读错误，不使用任何 Mock 适配器

### Requirement: 调用链重建连接器
系统 SHALL 内置提供方为 `LogTrace`、适配器类型为 `log-trace`、支持能力 `trace.query` 的真实连接器。其连接配置支持 `baseUrl`（必填，缺省取项目配置 `datasources.loki.baseUrl`）、`tenant`（可选）、`bearerToken`（可选密钥）与 `extraSelector`（可选，默认 `job="cascade-fault-lab"`）；`bearerToken` MUST 按统一敏感键规则脱敏，MUST NOT 出现在视图、错误消息或日志中。连通性探测 MUST 请求 `{baseUrl}/ready`，200 返回可用与耗时，非 200 或不可达返回不可用与可读原因。

#### Scenario: 内置调用链重建连接器可被列出
- **WHEN** 读取当前组织的连接器列表
- **THEN** 返回「调用链重建」连接器，适配器类型为 `log-trace`、能力含 `trace.query`，配置 schema 含 `baseUrl`、`tenant`、`bearerToken`、`extraSelector` 且 `bearerToken` 标记为密钥

#### Scenario: 初始配置取项目 Loki 地址
- **WHEN** 内置同步创建或补齐 `log-trace` 连接器且 `datasources.loki.baseUrl` 已配置
- **THEN** 该连接器配置包含 `"baseUrl":"<配置的 Loki 地址>"`，不覆盖已有其他配置键

#### Scenario: 探活请求 ready 且不泄露令牌
- **WHEN** 对 `log-trace` 连接器执行探测且配置了 `bearerToken`
- **THEN** 请求 `GET {baseUrl}/ready`，失败消息不包含令牌明文

### Requirement: 连接器初始配置回退
系统 SHALL 在初始化内置连接器配置时按回退链填充空值：`docker-state` 与 `docker-deploy` 的 `sshTarget` MUST 依次取 `datasources.docker.sshTarget` 与 `capture.sshTarget`；`log-trace` 的 `baseUrl` MUST 取 `datasources.loki.baseUrl`；当所有候选均为空时保持空字符串并由查询返回可读配置错误。内置同步补齐缺失键时 MUST NOT 覆盖已有用户配置。

#### Scenario: Docker SSH 目标回退到 capture.sshTarget
- **WHEN** 项目配置未提供 `datasources.docker.sshTarget` 但提供了 `capture.sshTarget`
- **THEN** 新建组织的 `docker-state` 与 `docker-deploy` 连接器配置中 `sshTarget` 为 `capture.sshTarget` 的值而非空字符串

#### Scenario: 补齐缺失键不覆盖已有值
- **WHEN** 已有 `log-trace` 连接器配置了自定义 `baseUrl` 且缺少其他可选项
- **THEN** 同步后既有 `baseUrl` 保持不变
