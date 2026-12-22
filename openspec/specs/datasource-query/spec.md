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
系统 SHALL 提供调用链与服务状态的查询入口；存在真实适配器时 MUST 返回真实数据并标注 `mock=false` 与数据源来源；无真实数据或适配器不可达时 MUST 返回可读错误或明确空结果，MUST NOT 用 Mock 数据冒充真实数据；仅当能力不存在任何真实适配器时才允许返回 `mock=true` 的占位结构。

#### Scenario: 调用链查询
- **WHEN** 按服务或 `traceId` 查询调用链且存在包含 `traces.json` 的事故样本
- **THEN** 返回从日志重建的调用链条目，含 `traceId`、`service`、`spanCount`、`durationMs`、`hasError`，且 `mock=false`

#### Scenario: 无样本时不伪造调用链
- **WHEN** 查询调用链但找不到与事故时间匹配的样本或样本缺少 `traces.json`
- **THEN** 返回失败错误说明原因，不返回 Mock 调用链

#### Scenario: 服务状态查询
- **WHEN** 查询某服务的运行状态且服务器 SSH 与 Prometheus 可用
- **THEN** 返回容器状态、重启次数、OOM 标记及窗口内 CPU/内存，且 `mock=false`

#### Scenario: SSH 不可达时服务状态返回错误
- **WHEN** 查询服务状态但服务器 SSH 命令失败或超时
- **THEN** 返回可读错误，不用 Mock 占位替代真实状态

### Requirement: 调用链、服务状态与部署历史的能力查询
系统 SHALL 在工具网关中支持调用链（`trace.query`）、服务状态（`service.state`）与部署历史（`deploy.history`）三类能力查询：调用链请求 MUST 支持按 `traceId` 或 `service` 查询并返回含 `traceId`、`service`、`spanCount`、`durationMs`、`hasError` 的条目；服务状态查询 MUST 返回含 `service`、`status`、`restartCount`、`cpuPercent`、`memoryMb` 的条目；部署历史查询 MUST 返回含 `service`、`version`、`changedAt`、`summary` 的部署条目列表。三类查询的真实适配器可用时 MUST 返回真实数据并标注 `mock=false`；仅当能力无真实适配器时 MUST 返回占位条目并显式标注 `mock=true`，MUST NOT 返回伪造的真实数据。

#### Scenario: 服务状态查询返回 Mock 占位
- **WHEN** 通过网关请求服务状态查询且仅有骨架适配器（无真实适配器）
- **THEN** 返回含 `mock: true` 的服务状态条目

#### Scenario: 调用链查询携带 traceId
- **WHEN** 通过网关请求调用链查询并传入 `traceId`
- **THEN** 返回匹配的调用链条目列表与 `mock=false` 标注；无匹配时返回空列表或可读错误说明

#### Scenario: 部署历史查询返回列表
- **WHEN** 通过网关请求部署历史查询且真实适配器可用
- **THEN** 返回含镜像版本、变更时间与摘要的 `deployments` 列表，且 `mock=false`

### Requirement: 事故上下文透传
系统 SHALL 在工具请求中透传事故标识以定位该事故的取证样本：Java 工具网关 MUST 接受请求头 `X-Incident-Id` 并写入查询请求；Python 诊断任务调用工具网关时 MUST 携带当前事故 ID；事故标识非法时 MUST 返回参数校验错误。调用链查询 MUST 优先按事故标识定位事故样本，事故找不到匹配样本时 MUST 返回原因而不是回退到其他样本。

#### Scenario: 诊断任务携带事故 ID 调用工具
- **WHEN** Python 诊断任务为事故 12 调用工具网关
- **THEN** 请求包含 `X-Incident-Id: 12`，Java 查询请求携带 `incidentId=12`

#### Scenario: 事故样本缺失时明确返回原因
- **WHEN** 事故 12 没有时间匹配的取证样本
- **THEN** 调用链查询返回未找到样本的原因，不读取其他事故样本冒充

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
系统 SHALL 在每次数据源查询结果中附带溯源信息：实际使用的适配器类型、连接器实例 ID 与实例名、环境标识、下发的查询描述、生效的时间窗与是否由后端补齐默认窗口、是否截断、是否部分失败与原因、执行耗时与取数时间。溯源信息 MUST NOT 包含任何连接器配置值或密钥。适配器 MUST NOT 返回伪造成真实数据的溯源。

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
- **WHEN** 请求未提供时间窗而适配器使用默认回看窗口
- **THEN** 溯源记录生效的时间窗并标注该窗口由后端补齐

### Requirement: 部分失败的如实标注
系统 SHALL 在组合能力（同一查询依赖多个数据源）部分子查询失败时，如实标注结果 `partial=true` 并给出原因，同时保留已成功获取的数据；MUST NOT 因部分失败而丢弃全部数据，也 MUST NOT 把部分失败伪装为完全成功。

#### Scenario: 服务状态部分指标获取失败
- **WHEN** 服务状态查询的容器事实成功但指标子查询失败
- **THEN** 返回容器事实数据并标注 `partial=true` 与失败原因

#### Scenario: 全部子查询成功不标部分失败
- **WHEN** 组合查询的所有子查询均成功
- **THEN** 结果不标注部分失败

### Requirement: 未接真实源能力的显式占位
系统 SHALL 在 `alerts.query` 与 `service.topology` 尚无真实适配器时提供骨架适配器返回占位结构，并 MUST 显式标注 `mock=true`；骨架适配器 MUST 以低于一切真实适配器的优先级参与 `auto` 路由，MUST NOT 在存在真实适配器时被选中，MUST NOT 伪造真实告警或真实拓扑数据。

#### Scenario: 无真实告警源时返回占位
- **WHEN** 请求 `alerts.query` 且该能力没有真实适配器
- **THEN** 返回 `mock=true` 的占位告警条目，不伪造真实告警

#### Scenario: 无真实拓扑源时返回空拓扑
- **WHEN** 请求 `service.topology` 且该能力没有真实适配器
- **THEN** 返回 `mock=true` 的空节点与边结构，不伪造真实拓扑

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
