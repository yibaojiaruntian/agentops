# datasource-query Specification

## Purpose
定义 AgentOps 数据源查询契约：指标时序查询与日志关键字检索的统一入参与返回结构、Mock 源的显式标注、时间窗口与结果截断规则，使诊断链路能以一致的方式获取证据而不必了解各数据源的差异。

## Requirements

### Requirement: 指标时序查询
系统 SHALL 提供按服务、指标名与时间窗口查询指标时序的能力，返回每个时序的标签集合与数据点（时间戳与数值）；查询结果 MUST 标注来源连接器与是否真实数据。

#### Scenario: 查询指定服务的指标
- **WHEN** 查询某服务在给定时间窗口内的指标
- **THEN** 返回该服务的时序列表，每条含标签与数据点

#### Scenario: 缺少指标名被拒绝
- **WHEN** 未提供指标名发起查询
- **THEN** 返回参数校验错误，不发起数据源调用

#### Scenario: 时间窗口非法被拒绝
- **WHEN** 结束时间早于开始时间
- **THEN** 返回参数校验错误

### Requirement: 指标查询结果标注真实性
系统 SHALL 在指标查询结果中标注该结果是否来自真实数据源；当使用未接入真实源的适配器时，MUST 标注为 Mock。

#### Scenario: 未接入源返回 Mock 标注
- **WHEN** 对一个仅有骨架实现的适配器发起指标查询
- **THEN** 返回结果中标注该数据为 Mock

### Requirement: 日志关键字检索
系统 SHALL 提供按服务、关键字与时间窗口检索日志的能力，返回匹配日志行与命中计数；关键字为空时 MUST 限定返回行数以避免一次返回整个日志文件。

#### Scenario: 关键字命中
- **WHEN** 用关键字检索某服务的日志
- **THEN** 返回匹配行与命中计数

#### Scenario: 无关键字时按上限截断
- **WHEN** 不提供关键字检索日志
- **THEN** 返回受上限约束的日志行，不返回整个文件

#### Scenario: 服务不存在
- **WHEN** 检索一个不存在的服务日志
- **THEN** 返回空结果与零命中计数，不返回错误

### Requirement: 查询结果截断
系统 SHALL 对单次查询返回的结果量设上限并在结果中标注是否被截断；超出上限时 MUST 保留前 N 条并标明已截断。

#### Scenario: 结果被截断时标注
- **WHEN** 查询返回的结果数量超过上限
- **THEN** 结果中标注已截断且实际条数不超过上限

### Requirement: 调用链与服务状态查询
系统 SHALL 提供调用链与服务状态的查询入口；存在真实适配器时 MUST 返回真实数据并标注 `mock=false` 与数据源来源；调用链 MUST 从 Loki 日志重建，服务状态 MUST 来自容器事实与 Prometheus 指标；适配器未配置、不可达、返回错误或无数据时 MUST 返回可读错误、明确空结果或 `not_obtained` 标注，MUST NOT 用 Mock 数据或本地样本冒充真实数据，MUST NOT 保留 Mock 占位适配器。

#### Scenario: 调用链查询
- **WHEN** 按服务或 `traceId` 查询调用链且 Loki 可用
- **THEN** 返回从 Loki 日志重建的调用链条目，含 `traceId`、`service`、`spanCount`、`durationMs`、`hasError`，且 `mock=false`

#### Scenario: 无样本时不伪造调用链
- **WHEN** 查询调用链但 Loki 不可达或时间窗内无日志数据
- **THEN** 不可达时返回可读错误、无数据时返回空列表或 `not_obtained` 标注，不返回 Mock 调用链也不读取样本目录

#### Scenario: 服务状态查询
- **WHEN** 查询某服务的运行状态且服务器 SSH 与 Prometheus 可用
- **THEN** 返回容器状态、重启次数、OOM 标记及窗口内 CPU/内存，且 `mock=false`

#### Scenario: SSH 不可达时服务状态返回错误
- **WHEN** 查询服务状态但服务器 SSH 命令失败或超时
- **THEN** 返回可读错误，不用 Mock 占位替代真实状态

### Requirement: 调用链、服务状态与部署历史的能力查询
系统 SHALL 在工具网关中支持调用链（`trace.query`）、服务状态（`service.state`）与部署历史（`deploy.history`）三类能力查询：调用链请求 MUST 支持按 `traceId` 或 `service` 查询并返回含 `traceId`、`service`、`spanCount`、`durationMs`、`hasError` 的条目；服务状态查询 MUST 返回含 `service`、`status`、`restartCount`、`cpuPercent`、`memoryMb` 的条目；部署历史查询 MUST 返回含 `service`、`version`、`changedAt`、`summary` 的部署条目列表。三类查询 MUST 由真实适配器返回真实数据并标注 `mock=false`；适配器不可用或执行失败时 MUST 返回可读错误、空结果或 `not_obtained` 标注，MUST NOT 返回 `mock=true` 的占位条目或伪造真实数据。

#### Scenario: 服务状态查询返回 Mock 占位
- **WHEN** 通过网关请求服务状态查询但组织未配置可用的真实适配器
- **THEN** 返回可读错误或 `not_obtained` 标注，不返回 `mock=true` 的服务状态条目

#### Scenario: 调用链查询携带 traceId
- **WHEN** 通过网关请求调用链查询并传入 `traceId`
- **THEN** 返回匹配的调用链条目列表与 `mock=false` 标注；无匹配时返回空列表或可读错误说明

#### Scenario: 部署历史查询返回列表
- **WHEN** 通过网关请求部署历史查询且真实适配器可用
- **THEN** 返回含镜像版本、变更时间与摘要的 `deployments` 列表，且 `mock=false`

### Requirement: 事故上下文透传
系统 SHALL 在工具请求中透传事故标识以解析查询所属组织与注入事故时间窗：Java 工具网关 MUST 接受请求头 `X-Incident-Id` 并写入查询请求；Python 诊断任务调用工具网关时 MUST 携带当前事故 ID；事故标识非法时 MUST 返回参数校验错误，事故不存在时 MUST 返回资源不存在错误。调用链查询 MUST 使用该事故标识解析组织与时间窗，MUST NOT 再按事故标识定位本地样本目录。

#### Scenario: 诊断任务携带事故 ID 调用工具
- **WHEN** Python 诊断任务为事故 12 调用工具网关
- **THEN** 请求包含 `X-Incident-Id: 12`，Java 查询请求携带 `incidentId=12` 并用其解析组织与事故时间窗

#### Scenario: 事故样本缺失时明确返回原因
- **WHEN** 事故对应时间窗内没有可重建的日志数据或 Loki 不可达
- **THEN** 返回可读错误、空结果或 `not_obtained` 标注，不读取其他事故样本冒充

#### Scenario: 事故不存在或标识非法明确报错
- **WHEN** 请求携带不存在的事故标识或非法 `X-Incident-Id`
- **THEN** 分别返回资源不存在错误与参数校验错误，不发起数据源查询

### Requirement: 实时远程日志检索
系统 SHALL 提供通过只读 SSH 直接检索服务器日志的日志适配器：按服务、关键字与时间窗口检索，MUST 对服务名与关键字做安全校验与转义，MUST 限制单次返回行数并在结果中标注命中总数与是否截断；SSH 目标未配置、命令失败或超时 MUST 返回可读错误，MUST NOT 回退到过期本地日志或伪造日志行。系统 SHALL 同时保留本地日志文件适配器用于离线回放与评测，并允许按能力路由在两者间切换。

#### Scenario: 实时事故读取服务器当前日志
- **WHEN** 日志能力路由到 `ssh-log` 并以某服务与关键字检索最近日志
- **THEN** 系统在诊断请求时通过 SSH 读取服务器日志目录，返回时间窗内的真实命中与 `source=ssh-log`

#### Scenario: 日志查询按时间窗过滤
- **WHEN** 远程日志返回的结果既有窗口内也有窗口外行
- **THEN** 仅返回时间窗内的日志行，并如实标注命中总数与截断标记

#### Scenario: 切换本地日志适配器
- **WHEN** 将日志能力路由切换为 `logfile`
- **THEN** 使用本地日志目录检索并返回同一结构的结果

### Requirement: 按工作空间解析与查询隔离
系统 SHALL 按查询请求所属组织（工作空间）解析连接器实例配置并执行数据源查询；不同组织的配置、路由、组合适配器依赖 MUST 相互隔离。查询 MUST 在调用开始时固定一份不可变配置快照；缺少当前组织连接器配置时 MUST 返回可读错误，MUST NOT 回退到其他组织或全局配置。服务状态等组合能力 MUST 使用同一组织的指标连接器配置。

#### Scenario: 不同组织查询指标使用各自配置
- **WHEN** 组织 A 与组织 B 配置了不同的 Prometheus 地址并分别查询指标
- **THEN** A 的查询请求只发送到 A 的地址，B 的查询请求只发送到 B 的地址

#### Scenario: 不同组织并发日志查询互不影响
- **WHEN** 组织 A（`ssh-log`）与组织 B（`logfile`）同时并发查询日志
- **THEN** 两个查询分别使用各自组织的连接器配置并返回各自来源的结果

#### Scenario: 缺少组织连接器配置不静默回退
- **WHEN** 当前组织没有某能力所需的连接器实例配置
- **THEN** 返回说明该组织未配置连接器的可读错误，不读取全局配置或其他组织配置

#### Scenario: 组合能力使用同组织指标配置
- **WHEN** 组织 A 查询服务状态且需要 Prometheus 指标补充
- **THEN** 容器状态与指标查询都使用组织 A 的连接器配置，不使用其他组织的 Prometheus 地址

#### Scenario: 进行中查询的配置快照一致
- **WHEN** 查询执行期间当前组织的连接器配置被更新
- **THEN** 在途查询仍按开始时的配置快照完成，后续查询使用更新后的配置

### Requirement: Loki 日志检索
系统 SHALL 通过 Loki HTTP API `GET /loki/api/v1/query_range` 执行日志检索：将服务名映射为 `<serviceLabel>="<service>"` 流选择器（可附加 `extraSelector`），将非空关键字合并为不区分大小写、任一关键字命中的行过滤条件，按请求时间窗口查询并按时间倒序取最新结果，再按时间正序返回不超过 `limit` 条日志。未提供时间窗口时 MUST 使用以当前时间结束、回看 1 小时的默认窗口。结果 MUST 返回统一的 `LogHit` 结构并标注 `source=loki`、`mock=false`；超过上限时 MUST 标注截断；HTTP 非 200 或响应解析失败时 MUST 返回可读错误且不泄露令牌。连通性探测 MUST 请求 `/ready` 并返回可用性与耗时。可选配置 `tenant` MUST 作为 `X-Scope-OrgID` 请求头发送，`bearerToken` MUST 作为 `Authorization: Bearer` 请求头发送。

#### Scenario: 按服务、关键字与时间窗检索
- **WHEN** 以服务 `order-service`、关键字 `timeout` 与指定时间窗查询 Loki
- **THEN** 请求 `query_range` 的 LogQL 含服务选择器与关键字行过滤，返回窗口内命中日志且 `source=loki`、`mock=false`

#### Scenario: 多关键字任一命中
- **WHEN** 提供多个关键字
- **THEN** 命中任一字面关键字的不区分大小写日志行被返回

#### Scenario: 超出上限保留最新并标注截断
- **WHEN** 时间窗内命中数超过 `limit` 且结果为按时间倒序获取
- **THEN** 仅返回最新 `limit` 条、按时间正序排列，并标注 `truncated=true`

#### Scenario: 缺少服务名或地址返回可读错误
- **WHEN** 请求缺少合法服务名，或连接器未配置 `baseUrl`
- **THEN** 返回失败结果与可读错误信息，不发起外部请求

#### Scenario: Loki 返回错误时保留可读原因且不泄露令牌
- **WHEN** Loki 返回非 200 或 `status != success`
- **THEN** 返回包含状态或错误信息的失败结果，且消息中不包含配置的 `bearerToken`

#### Scenario: 租户与令牌请求头传递
- **WHEN** 连接器配置了 `tenant` 与 `bearerToken`
- **THEN** 探测与查询请求分别携带 `X-Scope-OrgID` 与 `Authorization: Bearer <token>` 请求头

#### Scenario: 探活请求 ready
- **WHEN** 对 Loki 适配器执行连通性探测
- **THEN** 调用 `GET {baseUrl}/ready`，200 返回可用与耗时，非 200 或不可达返回不可用与可读原因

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
系统 SHALL 在每次数据源查询结果中附带溯源信息：实际使用的适配器类型、连接器实例 ID 与实例名、环境标识、下发的查询描述、生效的时间窗与是否由后端补齐默认窗口、时间窗来源（`timeRangeSource=model|incident|default`）、请求时间窗 `requestedWindow`、生效时间窗 `effectiveWindow`、是否被最大窗口截断 `windowClamped` 与截断原因 `clampReason`、是否未获取 `notObtained` 与原因 `notObtainedReason`、是否截断、是否部分失败与原因、执行耗时与取数时间。溯源信息 MUST NOT 包含任何连接器配置值或密钥。适配器 MUST NOT 返回伪造成真实数据的溯源。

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
- **WHEN** 请求未提供时间窗而溯源记录生效窗口
- **THEN** 溯源记录生效的时间窗并标注由后端补齐或由事故注入及其来源

#### Scenario: 时间窗截断被标注
- **WHEN** 注入的事故时间窗被最大窗口截断
- **THEN** 溯源包含 `requestedWindow`、`effectiveWindow`、`windowClamped=true` 与 `clampReason=max_window`

#### Scenario: 未获取结果被标注
- **WHEN** 查询因超过保留期未向数据源取数
- **THEN** 溯源与结果标注 `notObtained=true` 与 `notObtainedReason=retention_exceeded`

### Requirement: 部分失败的如实标注
系统 SHALL 在组合能力（同一查询依赖多个数据源）部分子查询失败时，如实标注结果 `partial=true` 并给出原因，同时保留已成功获取的数据；MUST NOT 因部分失败而丢弃全部数据，也 MUST NOT 把部分失败伪装为完全成功。

#### Scenario: 服务状态部分指标获取失败
- **WHEN** 服务状态查询的容器事实成功但指标子查询失败
- **THEN** 返回容器事实数据并标注 `partial=true` 与失败原因

#### Scenario: 全部子查询成功不标部分失败
- **WHEN** 组合查询的所有子查询均成功
- **THEN** 结果不标注部分失败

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

### Requirement: 事故时间窗注入
系统 SHALL 在工具网关保留模型显式提供的 `start/end` 并标记 `timeRangeSource=model`；时间窗缺失且请求携带有效事故标识时，系统 MUST 使用事故 `started_at` 与 `resolved_at` 计算时间窗 `[started_at - preMargin, min(resolved_at 或当前时间, started_at + maxWindow) + postMargin]` 并标记 `timeRangeSource=incident`，`preMargin` 与 `postMargin` 默认 60 秒、`maxWindow` 默认 10 分钟且均可配置。结束时间受 `started_at + maxWindow` 截断时，溯源 MUST 标注 `windowClamped=true` 与 `clampReason=max_window`。时间窗注入 MUST 作用于 `metrics.query`、`logs.search`、`trace.query`、`alerts.query`、`service.state`，`deploy.history`、`service.topology` MUST NOT 注入；无时间窗也无事故上下文时 MUST 标记 `timeRangeSource=default`。

#### Scenario: 缺失时间窗时按事故窗口注入
- **WHEN** 模型调用 `query_metrics` 未传 `start/end`，请求携带事故 12，其 `started_at=2026-12-22 08:57:07`、`resolved_at` 为空，且当前时间晚于 `started_at + 10min`
- **THEN** 查询生效窗口为 `[2026-12-22 08:56:07, 2026-12-22 09:08:07]`，溯源标记 `timeRangeSource=incident`

#### Scenario: 模型显式时间窗优先
- **WHEN** 模型调用 `query_logs` 显式传入 `start` 与 `end`
- **THEN** 查询使用模型传入的时间窗且溯源标记 `timeRangeSource=model`，不被事故窗口覆盖

#### Scenario: 超过最大窗口被截断
- **WHEN** 事故 `resolved_at` 距 `started_at` 超过 `maxWindow`
- **THEN** 生效窗口结束时间截断为 `started_at + maxWindow + postMargin`，溯源标记 `windowClamped=true` 与 `clampReason=max_window`

#### Scenario: 非时间序列能力不注入时间窗
- **WHEN** 模型调用 `get_topology` 或 `get_deploy_history` 且未传时间参数
- **THEN** 不注入事故时间窗，溯源 `timeRangeSource=default`

### Requirement: 查询时间参数解析与校验
系统 SHALL 在工具网关与连接器查询入口解析 `start/end`：支持不带偏移的 ISO-8601 与带时区偏移的 ISO-8601（如 `Z`、`+08:00`），带偏移的时间 MUST 按服务器本地时区归一。时间格式非法、`start > end`、`start` 或 `end` 晚于当前时间超过 60 秒时，系统 MUST 返回参数校验错误（HTTP 400），MUST NOT 发起数据源请求。

#### Scenario: 带偏移的 ISO-8601 时间被归一
- **WHEN** 传入 `start=2026-12-22T00:57:07Z` 且服务器时区为东八区
- **THEN** 解析得到的查询时间为本地时间 `2026-12-22 08:57:07`

#### Scenario: 非法格式或倒置区间返回参数校验错误
- **WHEN** `start` 格式非法或 `start` 晚于 `end`
- **THEN** 返回 HTTP 400 参数校验错误，不发起数据源请求

#### Scenario: 未来时间被拒绝
- **WHEN** `start` 或 `end` 晚于当前时间超过 60 秒
- **THEN** 返回 HTTP 400 参数校验错误，不发起数据源请求

### Requirement: 查询保留期与未获取标注
系统 SHALL 按保留期配置（`retention.metricsHours`、`retention.logsHours`，默认 168 小时）校验查询时间窗：当请求时间窗的结束时间早于保留期起点时，系统 MUST 返回 `notObtained=true`、`notObtainedReason=retention_exceeded` 与可读说明，并保留统一结果信封字段；系统 MUST NOT 向数据源发起无意义查询或返回伪造数据。

#### Scenario: 超出保留期返回未获取
- **WHEN** 查询某一数据源且请求时间窗的结束时间早于其保留期起点
- **THEN** 返回 `notObtained=true` 与 `notObtainedReason=retention_exceeded`，不向数据源发起请求

#### Scenario: 保留期内查询不标未获取
- **WHEN** 查询时间窗位于保留期内
- **THEN** 查询正常执行，`notObtained=false`

### Requirement: 调用链从 Loki 日志重建
系统 SHALL 使 `trace.query`（适配器 `log-trace`）通过 Loki `query_range` 读取实验床各服务的结构化日志并重建调用链：按作业标签选择器（默认 `job="cascade-fault-lab"`，可附加 `extraSelector`）查询全部服务日志并过滤 `spanName` 含 `/actuator/` 的噪声行，`service` 过滤 MUST 在重建后按「该 trace 是否包含此服务」应用；以 `(traceId, spanId)` 去重并保留信息最全的一条 span，再按 `traceId` 聚合输出含 `traceId`、`service`、`spanCount`、`durationMs`、`hasError` 的条目，其中 `durationMs` 取该 trace 的最大值、`hasError` 为任一 span 的 `errorType` 非空、`service` 取根 span 所属服务。系统 MUST 支持按 `traceId` 与 `service` 过滤、按 `durationMs` 倒序并按 `limit` 截断；MUST NOT 读取本地样本目录的 `traces.json` 或回退到其他事故样本。

#### Scenario: 从 Loki 重建调用链并标注真实来源
- **WHEN** 时间窗内 Loki 存在某 trace 的多条 span 日志且路由指向 `log-trace`
- **THEN** 返回从日志重建的调用链条目，含 `traceId`、`service`、`spanCount`、`durationMs`、`hasError`，且 `mock=false`、`source=log-trace`

#### Scenario: 过滤 actuator 且同一 span 多行取信息最全
- **WHEN** 某 trace 的日志包含 `/actuator/` span 与同一 `(traceId, spanId)` 的多行记录（其中一行带 `durationMs` 与 `errorType`），且该 trace 的 span 分布在多个服务
- **THEN** actuator 行不出现在结果中，该 span 只计一次并采用信息最全行的字段

#### Scenario: 按 traceId 与 service 过滤并按耗时倒序
- **WHEN** 查询传入 `traceId` 或 `service` 与 `limit`
- **THEN** 仅返回命中过滤条件的 trace，按 `durationMs` 倒序且不超过 `limit`

#### Scenario: Loki 无数据时不读取样本目录
- **WHEN** Loki 查询成功但时间窗内没有可重建的 span
- **THEN** 返回空调用链列表且 `mock=false`；即使本地存在事故样本目录也不读取其 `traces.json`

### Requirement: 调用链查询分页与截断标注
系统 SHALL 处理 Loki 单次查询返回条数上限：单页返回达到上限时 MUST 以最后一条的纳秒时间戳为游标继续查询后续时间片，直到时间窗耗尽或累计读取行数达到 `trace.maxLines`（默认 20000）。因达到 `trace.maxLines` 提前结束时 MUST 标注 `truncated=true` 且溯源 `partial=true`，并在 `partialReason` 中说明达到行数上限，结果基于已读取行重建。

#### Scenario: 超过单页上限自动翻页
- **WHEN** 时间窗内的日志行数超过 Loki 单次查询上限且未达到 `trace.maxLines`
- **THEN** 系统按时间游标继续查询后续分片并合并结果，不重复也不漏读

#### Scenario: 达到行数上限停止并标注
- **WHEN** 累计读取行数达到 `trace.maxLines` 而时间窗尚未耗尽
- **THEN** 停止翻页，结果标注 `truncated=true`，溯源 `partial=true` 且 `partialReason` 说明行数上限

### Requirement: 服务状态故障证据与相对基线
系统 SHALL 在服务状态查询中提供故障判据证据：`cpuWindowPeakPercent`（服务窗口内 `process_cpu_usage` 峰值百分比）、`cpuPeerMedianPeakPercent`（同一窗口内其他受管服务 `process_cpu_usage` 峰值的中位数）、`cpuRelativeRatio`（目标服务峰值除以其同窗口其他服务峰值中位数的比值）、`containerMemoryPeakMb`（容器 cgroup 内存窗口峰值）、`containerShmemPeakMb`（容器 tmpfs/shmem 窗口峰值）与 `containerMemoryLimitMb`（容器内存上限）；既有 `cpuPercent`、`memoryMb` 字段 MUST 保持兼容。CPU 与内存统计 MUST 取事故时间窗（或模型显式时间窗）内的峰值或统计值，MUST NOT 只返回查询当刻的最后一个采样点。任一指标在窗口内不存在、查询失败或分母不大于 0 时，对应字段 MUST 为 null 并在溯源或说明中标注未获取，MUST NOT 以 0 或猜测值填充。容器内存与 shmem 数据 MUST 来自 Prometheus 采集的服务容器内存指标（`process_container_memory_used_bytes`、`process_container_memory_shmem_bytes`、`process_container_memory_limit_bytes`），并在实验床采集脚本的 `metrics.csv` 中同样落盘。

#### Scenario: 服务状态查询绑定事故时间窗
- **WHEN** 模型调用 `get_service_state` 未传时间参数且请求携带事故标识
- **THEN** 网关按事故时间窗查询服务状态指标，溯源标记 `timeRangeSource=incident`

#### Scenario: CPU 注入窗口返回峰值与相对倍数
- **WHEN** 事故窗口内目标服务 `process_cpu_usage` 峰值为 0.55，其他服务峰值为 0.21、0.18 等且中位数为 0.20
- **THEN** 服务状态返回 `cpuWindowPeakPercent=55.0`、`cpuPeerMedianPeakPercent=20.0`、`cpuRelativeRatio=2.75`，且 `mock=false`

#### Scenario: 内存注入窗口返回容器内存与 shmem 峰值
- **WHEN** 事故窗口内目标服务容器 shmem 峰值为 60MB、容器内存峰值为 350MB、内存上限为 380MB
- **THEN** 服务状态返回 `containerShmemPeakMb=60.0`、`containerMemoryPeakMb=350.0`、`containerMemoryLimitMb=380.0`

#### Scenario: 指标缺失如实标注且不填零
- **WHEN** Prometheus 中没有目标服务的 `process_container_memory_shmem_bytes` 序列
- **THEN** `containerShmemPeakMb` 为 null 且结果标注该项未获取，不以 0 充当正常

### Requirement: 容器级 CPU 服务状态证据

系统 SHALL 在服务状态查询中提供容器级 CPU 证据字段：`containerCpuUsagePeakCores`（事故时间窗内由 PromQL `rate(process_container_cpu_usage_seconds[1m])` 按原始抓取样本计算的容器 cgroup CPU 用量最大速率，单位核）、`containerCpuQuotaCores`（窗口内生效的最小正配额核数，无限配额时为 null）、`containerCpuSaturationPeakPercent`（窗口用量峰值除以配额再乘 100，配额缺失或不大于 0 时为 null）、`containerCpuPeerMedianPeakCores`（同一窗口内其他受管服务容器 CPU 峰值核数的中位数）、`containerCpuRelativeRatio`（目标服务峰值除以其同窗口其他服务峰值中位数，分母不大于 0 时为 null）与 `containerCpuThrottledRatioPercent`（窗口内被 CFS 节流周期增量占周期增量的百分比）。容器 CPU 证据 MUST 来自 Prometheus 中的 `process_container_cpu_usage_seconds`、`process_container_cpu_quota_cores`、`process_container_cpu_periods` 与 `process_container_cpu_throttled_periods` 序列，并在实验床采集脚本的 `metrics.csv` 中落盘。既有 JVM `process_cpu_usage` 相关字段 MUST 保持兼容并仅作为辅助证据。容器 CPU 用量速率 MUST 由 PromQL `rate()[1m]` 按原始抓取样本计算，MUST NOT 直接对区间查询返回的步长对齐点差分（避免 5s 抓取在 2s 步长网格上被放大）。配额 MUST 取窗口内最小正配额，MUST NOT 取恢复后的窗口末值冲淡注入期间饱和率。任一容器 CPU 指标缺失、查询失败、无限配额、数据点不足或分母不大于 0 时，对应字段 MUST 为 null 并在溯源或说明中标注未获取，MUST NOT 以 0 或猜测值填充。

#### Scenario: 受配额限制的注入窗口返回容器 CPU 证据
- **WHEN** 事故窗口内目标服务容器 CPU 配额为 0.7 核，由 `rate()[1m]` 计算的容器 CPU 用量峰值约为 0.68 核，节流周期增量占周期增量超过 50%
- **THEN** 服务状态返回 `containerCpuUsagePeakCores≈0.68`、`containerCpuQuotaCores=0.7`、`containerCpuSaturationPeakPercent≈97`、`containerCpuThrottledRatioPercent>50`，且 `mock=false`

#### Scenario: 按抓取样本计算速率，不受查询步长影响
- **WHEN** Prometheus 每 5s 抓取一次，查询窗口步长为 2s，目标容器配额 0.7 核且注入期间用量顶满配额
- **THEN** `containerCpuUsagePeakCores` 与 `containerCpuQuotaCores=0.7` 的比值对应的 `containerCpuSaturationPeakPercent` 约为 99%–100%，不得出现约 1.75 核 / 250% 这类步长差分虚高

#### Scenario: 窗口内含恢复后配额不冲淡饱和率
- **WHEN** 事故窗口内目标容器配额先被收紧到 0.7 核并打满，随后恢复为 2.0 核
- **THEN** `containerCpuQuotaCores=0.7` 且 `containerCpuSaturationPeakPercent≈99.93`，不得取窗口末值 2.0 把饱和率冲淡到约 35%

#### Scenario: 无限配额容器不伪造饱和率
- **WHEN** 目标服务容器运行在无限 CPU 配额下（`cpu.max` 为 `max`），窗口内有 CPU 用量但无配额
- **THEN** `containerCpuUsagePeakCores` 返回实测峰值，`containerCpuQuotaCores` 与 `containerCpuSaturationPeakPercent` 为 null，结果标注配额未获取，不以 0 或 100 填充

#### Scenario: 跨服务容器 CPU 相对基线
- **WHEN** 窗口内目标服务容器 CPU 峰值核数为 0.68，其他受管服务峰值核数为 0.02、0.01、0.01，其中位数为 0.01
- **THEN** 服务状态返回 `containerCpuPeerMedianPeakCores=0.01` 与 `containerCpuRelativeRatio=68`，且不除零

#### Scenario: 容器 CPU 指标缺失如实标注
- **WHEN** Prometheus 中没有目标服务的 `process_container_cpu_usage_seconds` 序列，或周期序列在窗口内无增量
- **THEN** 对应容器 CPU 字段为 null 且 provenance `partialReason` 包含容器 CPU 未获取原因，不填 0

#### Scenario: JVM 字段保留为辅助证据
- **WHEN** 查询服务状态且 JVM 与容器 CPU 指标均可用
- **THEN** 结果同时保留 `cpuPercent`、`cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio` 等 JVM 字段与新增容器 CPU 字段，两者语义独立且不互相覆盖
