# connector-registry Specification (delta)

## ADDED Requirements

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

## MODIFIED Requirements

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

## REMOVED Requirements

### Requirement: 能力清单与骨架适配器注册
**Reason**: 7 项能力均已由真实适配器提供，骨架 Mock 适配器与对应注册配置已删除，路由不再允许选择 Mock 适配器。

**Migration**: 采用新增的「能力清单与适配器注册」要求：能力与默认路由补齐行为保持不变，但不再注册或返回 `mock=true` 的骨架适配器；无可用真实适配器时返回可读错误。
