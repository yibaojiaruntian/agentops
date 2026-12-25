# agent-tool-loop Specification

## Purpose
定义 AgentOps 诊断引擎（Python）的 Agent 闭环契约：工具注册与执行、上下文构建与标签隔离、LLM 预算控制、工具调用循环、输出契约校验与证据账本，使「结论可回溯到证据」具备可验证的执行底座。

## Requirements

### Requirement: 工具注册与执行
诊断引擎 SHALL 提供工具注册表，每个工具至少包含名称、用途描述与参数 schema；注册后的工具 MUST 能产出 OpenAI function calling 格式的 tools 数组。工具执行 MUST 捕获所有异常并返回可读文本，MUST NOT 因工具失败中断诊断循环；未知工具 MUST 返回可用工具清单。

#### Scenario: 工具 schema 可直接用于模型调用
- **WHEN** 引擎获取注册工具清单
- **THEN** 返回的每个工具含 `type=function` 与 `function.name` / `function.description` / `function.parameters`

#### Scenario: 工具执行异常不中断循环
- **WHEN** 某工具执行抛出异常
- **THEN** 执行结果是一段可读错误文本，循环继续，模型可换工具重试

#### Scenario: 未知工具给出可用清单
- **WHEN** 模型请求未注册的工具名
- **THEN** 返回包含可用工具名的错误文本，不抛异常

### Requirement: 工具集与 Mock 标注
诊断引擎 SHALL 提供 `query_metrics`、`query_logs`、`get_service_state`、`get_trace`、`get_deploy_history` 五个工具；五个工具 MUST 全部通过 Java 工具网关获取数据，MUST NOT 在 Python 侧直接返回本地 Mock 结构。工具请求 MUST 携带当前事故标识（`X-Incident-Id`，无事故时可不带）；`get_trace` MUST 支持可选的 `start/end` 时间参数，未提供时由 Java 网关注入事故时间窗。Java 网关返回真实适配器数据时工具 MUST 原样保留 `mock=false`；工具 MUST NOT 自行补全或伪造 `mock=true` 占位结构；工具网关不可达或查询失败时 MUST 返回可读错误文本或保留网关的 `notObtained` 标注且不中断循环。

#### Scenario: 指标与日志工具返回真实数据
- **WHEN** 模型调用 `query_metrics` 或 `query_logs`
- **THEN** 工具通过 Java 工具网关查询并返回结构化观察

#### Scenario: 骨架工具显式标注 Mock
- **WHEN** 模型调用 `get_trace` 且该能力没有可用的真实数据
- **THEN** 工具观察保留网关返回的可读错误、空结果或 `notObtained` 标注，不出现 `mock=true` 的占位结构

#### Scenario: 不补全 Mock 占位
- **WHEN** 模型调用任一工具且网关返回失败、空结果或 `notObtained=true`
- **THEN** 工具观察保留可读错误或未获取标注，不出现 `mock=true` 的占位结构

#### Scenario: 真实源可用时返回非 Mock 数据
- **WHEN** 模型调用 `get_service_state`、`get_trace` 或 `get_deploy_history` 且真实适配器可用
- **THEN** 工具返回含 `mock: false` 与真实来源的观察，不附加 Mock 占位

#### Scenario: 诊断任务透传事故标识
- **WHEN** 诊断任务为事故 12 调用任意工具
- **THEN** 工具网关请求头包含 `X-Incident-Id: 12`

#### Scenario: 五个工具均经工具网关
- **WHEN** 模型调用任意一个已注册工具
- **THEN** 工具通过 Java 工具网关 `POST /api/agent/tools/{tool}` 获取数据并返回结构化观察

#### Scenario: 网关不可达降级
- **WHEN** 工具网关未配置或不可达
- **THEN** 工具返回可读错误文本，循环继续

### Requirement: 上下文构建与标签隔离
诊断引擎 SHALL 由事故信息、告警与工具观察拼装模型上下文，并执行预算截断与脱敏；上下文 MUST NOT 包含评测标签（`label.json` 内容、带样本目录名的实验日志注入行等）。发起模型调用前 MUST 执行标签泄漏自检，命中即拒绝调用并记录失败原因。

#### Scenario: 正常上下文通过自检
- **WHEN** 上下文只含事故、告警与工具观察
- **THEN** 自检通过，允许发起模型调用

#### Scenario: 命中标签词拒绝调用
- **WHEN** 上下文包含 `label.json` 或 `root_cause_service` 等标签词
- **THEN** 自检失败，不发起模型调用，任务记录失败原因

### Requirement: LLM 预算控制
诊断引擎 SHALL 在每次模型调用后按 usage 估算费用并累计；累计费用 MUST NOT 超过配置的单任务预算上限。密钥 MUST 只在运行时读取，MUST NOT 写入代码、日志、数据库或接口返回。

#### Scenario: 单任务费用超限即停止
- **WHEN** 累计费用达到或超过 `llm.maxBudgetYuanPerRun`
- **THEN** 停止后续模型调用并按降级口径处理

#### Scenario: 密钥不出现在任何输出
- **WHEN** 任务失败或成功返回
- **THEN** 返回内容与日志中都不含密钥值

### Requirement: 工具调用循环与结束判定
诊断引擎 SHALL 以 `messages` 数组执行工具调用循环：模型返回 `tool_calls` 则逐个执行并按 `tool_call_id` 回填工具消息后继续；模型不再返回 `tool_calls` 即结束并解析结论。循环 MUST 受最大轮数约束；达到轮数上限、费用上限或契约校验失败时 MUST 降级为 `abstain` 并记录原因。

#### Scenario: 模型一次出结论
- **WHEN** 模型第一轮就返回无 `tool_calls` 的结论
- **THEN** 循环结束，产出结构化结论

#### Scenario: 工具轮次后出结论
- **WHEN** 模型先调用工具、再在后续轮返回结论
- **THEN** 循环按轮执行并最终产出结论，每轮工具调用都有对应步骤

#### Scenario: 达到轮数上限降级
- **WHEN** 模型持续调用工具直到达到 `agent.maxRounds`
- **THEN** 停止循环，结论降级为 `abstain`，记录「达到轮数上限」原因

### Requirement: 输出契约校验
诊断引擎 SHALL 按输出契约校验模型结论：必需字段为 `verdict`、`confidence`、`root_cause_service`、`fault_type`、`evidence`、`ruled_out`、`not_obtained`、`explanation`、`next_steps`；`verdict` MUST 为 `likely`/`possible`/`unlikely`/`abstain` 之一，`confidence` MUST 为 `strong`/`moderate`/`weak` 之一。非法 JSON 或无法补全的非法枚举 MUST 降级为 `abstain`；缺失的可选字段 MUST 补全默认值。

#### Scenario: 合法结论通过校验
- **WHEN** 模型输出合法 JSON 且枚举合法
- **THEN** 校验通过并原样保留结论

#### Scenario: 非法 JSON 降级
- **WHEN** 模型输出不是合法 JSON
- **THEN** 结论降级为 `abstain`，并记录原因

#### Scenario: 未知 verdict 归一
- **WHEN** 模型输出的 `verdict` 不在允许集合内
- **THEN** 归一为 `abstain`

### Requirement: 证据账本与步骤产出
诊断引擎 SHALL 把每次工具观察结构化为证据条目（含证据类型、来源、位置标识、观察结论与立场），并产出每轮步骤（轮次、标题、工具、摘要、证据引用）；步骤与证据 MUST 能回写 Java 并可按事故查询。

#### Scenario: 工具观察进入证据账本
- **WHEN** 一轮工具调用完成
- **THEN** 生成对应证据条目与步骤，步骤含工具名与证据引用

#### Scenario: 证据立场可区分
- **WHEN** 证据用于排除某假设或未能获取
- **THEN** 证据分别标记为 `rule_out` 或 `not_obtained`，与 `support` 可区分

### Requirement: 工具层保留溯源信息
诊断引擎工具层 SHALL 原样保留 Java 网关返回的溯源信息（适配器类型、连接器实例 ID 与实例名、环境、查询描述、时间窗、时间窗来源 `timeRangeSource`、请求时间窗 `requestedWindow`、生效时间窗 `effectiveWindow`、`windowClamped` 与 `clampReason`、`notObtained` 与 `notObtainedReason`、截断、部分失败与原因、耗时），MUST NOT 丢弃或改写这些字段。工具摘要 MUST 在摘要化后仍保留溯源与未获取标注，使模型与人复核都能看到证据来源与条件。

#### Scenario: 工具摘要保留溯源
- **WHEN** 模型调用 `query_logs` 且网关返回带溯源的结果
- **THEN** 工具返回的观察中仍可读到适配器类型、实例与环境、查询描述与时间窗

#### Scenario: 时间窗来源与未获取透传
- **WHEN** 网关返回 `timeRangeSource=incident`、`windowClamped=true` 或 `notObtained=true` 的结果
- **THEN** 工具摘要保留这些字段与原因，不被摘要化丢弃

#### Scenario: 部分失败如实呈现
- **WHEN** 网关返回 `partial=true` 的结果
- **THEN** 工具观察中保留部分失败标记与原因，不呈现为完全成功

### Requirement: 证据账本记录证据来源条件
诊断引擎证据账本 SHALL 在记录工具观察时保留溯源信息，证据的定位标识 MUST 优先使用查询描述与生效时间窗 `effectiveWindow`（缺省退回时间窗 `timeRange`），使每条证据可追溯到具体的实例与查询条件。未获取的工具观察 MUST 以 `not_obtained` 立场记录并保留 `notObtainedReason`。

#### Scenario: 证据定位标识使用查询条件
- **WHEN** 一轮工具调用完成且返回带溯源的观察
- **THEN** 生成的证据条目定位标识包含查询描述与生效时间窗，而不只是轮次编号

#### Scenario: 未获取观察记为 not_obtained
- **WHEN** 一轮工具调用返回 `notObtained=true` 与原因 `retention_exceeded`
- **THEN** 证据账本记录 `not_obtained` 立场条目并保留该原因

### Requirement: 告警与拓扑工具
诊断引擎 SHALL 提供 `query_alerts`（能力 `alerts.query`）与 `get_topology`（能力 `service.topology`）两个工具，均通过 Java 工具网关获取数据；网关返回真实数据时工具 MUST 原样保留 `mock=false` 与结构化字段（告警的 `metric`、`value`、`threshold`、状态），网关返回 `notObtained` 时 MUST 保留未获取标注与原因。

#### Scenario: 告警工具经网关查询
- **WHEN** 模型调用 `query_alerts`
- **THEN** 工具通过 Java 工具网关请求 `alerts.query` 能力并返回含结构化告警字段的观察

#### Scenario: 拓扑工具经网关查询
- **WHEN** 模型调用 `get_topology`
- **THEN** 工具通过 Java 工具网关请求 `service.topology` 能力并返回结构化观察；不可用时保留可读错误或 `notObtained` 标注

### Requirement: 告警上下文结构化呈现
诊断引擎构建模型上下文时 SHALL 以结构化字段渲染告警（告警名、服务、`metric`、`value`、`threshold`、状态与摘要），使模型能看到指标数值与阈值；MUST NOT 依赖原始负载顶层的扁平键。缺失的字段 MUST 明确标注为未知或不渲染，MUST NOT 伪造数值。

#### Scenario: 聚合格式告警在上下文中呈现指标与阈值
- **WHEN** 诊断负载中的告警含 `metric=process_cpu_usage`、`value=350`、`threshold=350`
- **THEN** 模型上下文的告警段落包含该指标名、数值与阈值

#### Scenario: 缺失字段不伪造
- **WHEN** 告警缺少数值或阈值
- **THEN** 上下文中该字段标注为未知或不渲染，不填入猜测值

### Requirement: 时间上下文注入
诊断引擎构建初始上下文时 SHALL 把服务端当前时间、事故开始/结束时间与事故生效时间窗写入系统提示词，并明确时间参数约定：调用带 `start/end` 的时间类工具（`query_metrics`、`query_logs`、`get_trace`）时默认留空由 Java 工具网关注入事故时间窗，`query_alerts` 无需传时间；系统 MUST NOT 要求模型自行推算当前时间或事故日期。事故生效时间窗 MUST 与工具网关同口径：`[started_at - preMarginSeconds, min(resolved_at 或当前时间, started_at + maxWindowSeconds) + postMarginSeconds]`，窗口被 `maxWindowSeconds` 截断时 MUST 在提示词中说明截断与 `clampReason=max_window`；未解决事故 MUST 说明结束时间以当前时间锚定。

#### Scenario: 注入当前时间与事故时间窗
- **WHEN** 诊断事故 `started_at=2026-12-24 17:55:18`、未解决，服务端当前时间为 `2026-12-24 17:58:12`，默认时间窗配置 `pre=60s/post=60s/max=600s`
- **THEN** 系统提示词包含当前时间 `2026-12-24 17:58:12`、事故开始时间与生效时间窗 `2026-12-24 17:54:18 ~ 2026-12-24 17:59:12`

#### Scenario: 已解决事故按 resolved_at 锚定结束时间
- **WHEN** 事故 `started_at=2026-12-24 17:55:18`、`resolved_at=2026-12-24 17:57:00`，服务端当前时间为 `2026-12-24 18:30:00`
- **THEN** 系统提示词中的生效时间窗结束时间为 `2026-12-24 17:58:00`（`resolved_at + postMarginSeconds`）

#### Scenario: 超过最大时间窗时截断并说明
- **WHEN** 事故 `started_at=2026-12-24 17:55:18`、`resolved_at=2026-12-24 18:20:00`
- **THEN** 系统提示词中的生效时间窗结束时间为 `2026-12-24 18:06:18`（`started_at + maxWindowSeconds + postMarginSeconds`），并说明已按 `max_window` 截断

#### Scenario: 明确时间参数留空由后端注入
- **WHEN** 诊断引擎构建系统提示词
- **THEN** 提示词要求模型调用 `query_metrics`、`query_logs`、`get_trace` 时不要传 `start/end`（留空），由后端自动注入事故生效时间窗，并禁止自行猜测当前时间或事故日期

#### Scenario: 缺少开始时间时安全降级
- **WHEN** 事故负载缺少 `started_at` 或其格式非法
- **THEN** 诊断引擎仍正常构建上下文，注入当前时间并说明事故生效时间窗不可用，不抛异常

### Requirement: 指标摘要优先保留有效序列
诊断引擎对 `query_metrics` 工具观察做摘要化时，SHALL 先对全部返回序列生成统计摘要，再按数值幅度（`max(|min|, |max|)`）降序稳定排序并保留前 5 条；数值全为 0 或缺失的序列 MUST 排在非零序列之后。摘要 MUST 保留 `seriesCount`（全部序列数）并给出 `omittedSeriesCount`（未展示的序列数），MUST NOT 仅按返回顺序截取前 5 条而丢弃数值幅度更大的序列。

#### Scenario: 零值序列不再挤掉高延迟序列
- **WHEN** `query_metrics` 返回 15 条序列，前 5 条的 `max` 均为 0，第 9 条的 `max` 为 0.407
- **THEN** 摘要的 `series` 含该高延迟序列（`max` 为 0.407），`seriesCount` 为 15，`omittedSeriesCount` 为 10

#### Scenario: 全零指标保持原顺序并限制条数
- **WHEN** `query_metrics` 返回 8 条全零序列
- **THEN** 摘要只展示前 5 条（保持原顺序），`omittedSeriesCount` 为 3

### Requirement: 终端结论提交与校验重试
系统 SHALL 注册终端提交工具 `submit_conclusion`，其参数 schema MUST 声明 verdict、confidence、fault_type 的枚举与必填字段；工具调用循环 MUST 拦截该工具作为最终结论提交，不将其转发到数据源网关。结论校验失败时 MUST 把错误反馈给模型并最多重试 2 次；仍失败 MUST 输出兜底 inconclusive（verdict=abstain）并在 explanation 说明原因。

#### Scenario: 通过终端工具提交合法结论
- **WHEN** 模型调用 `submit_conclusion` 且参数满足输出契约
- **THEN** 循环结束并返回规整后的结论，evidence 与 ledger 合并落账

#### Scenario: 校验失败重试后仍失败写兜底
- **WHEN** 模型连续三次调用 `submit_conclusion` 都缺少必填字段或使用非法枚举
- **THEN** 循环返回 verdict=abstain 的兜底报告，explanation 说明校验重试失败，且不抛出异常

### Requirement: 最后一轮强制提交
系统 SHALL 在达到最大轮次预算的最后一轮或触发硬守卫时禁用工具并强制模型提交 JSON 结论；强制提交的解析/校验失败 MUST 最多修正重试 2 次，仍失败 MUST 返回带轮次原因的兜底报告。系统 SHALL 在提示词中说明轮次预算并要求至少预留 1 轮用于提交。

#### Scenario: 最后一轮禁用工具
- **WHEN** 工具调用轮次达到最大轮次预算的前一轮
- **THEN** 下一次模型调用不携带工具列表，只要求输出 JSON 结论

#### Scenario: 强制提交仍非法则降级
- **WHEN** 强制提交轮模型输出无法解析或不符合契约且修正重试 2 次仍失败
- **THEN** 返回 verdict=abstain 的报告，explanation 包含轮次信息

### Requirement: 连续空错工具观察守卫
系统 SHALL 统计连续的工具观察为空或错误的轮次：连续 3 轮 MUST 追加软提醒，连续 5 轮 MUST 追加硬提醒并在下一轮强制提交结论；出现非空非错观察时计数 MUST 清零。

#### Scenario: 连续三轮空错触发软提醒
- **WHEN** 连续 3 轮所有工具调用均返回错误或空结果
- **THEN** 对话中追加一条要求调整查询或提交结论的软提醒

#### Scenario: 连续五轮空错触发硬提醒并强制提交
- **WHEN** 连续 5 轮所有工具调用均返回错误或空结果
- **THEN** 追加硬提醒，下一次模型调用不携带工具列表并强制提交结论

### Requirement: 弃权报告保留已有证据
系统 SHALL 在弃权（abstain）或兜底 inconclusive 报告中从证据账本抢救已有内容：evidence MUST 包含账本中已记录的工具证据，ruled_out MUST 包含标记为排除的条目，not_obtained MUST 包含未获取条目，不得将三者全部置空。

#### Scenario: 轮次耗尽弃权保留工具证据
- **WHEN** 模型执行过工具调用后因轮次耗尽或强制提交失败而弃权
- **THEN** 报告的 evidence 非空且包含此前工具观察的 source/locator/observation

### Requirement: 诊断提示词包含 SOP 与停止条件
系统 SHALL 在系统提示词中给出诊断 SOP 与停止条件：确认告警症状、检查服务状态/部署/拓扑邻居、用指标/日志/调用链验证并排除、证据足够或到达轮次/预算边界时提交结论；系统提示词 MUST 给出时间上下文中的 requestedWindow 与 effectiveWindow，并明确工具时间参数默认留空由 Java 网关注入、显式传入需说明理由。

#### Scenario: 提示词含 SOP 与轮次预算
- **WHEN** 构造初始 messages
- **THEN** system 提示词包含 SOP 步骤、停止条件、轮次预算与至少预留一轮提交的说明

#### Scenario: 请求窗口与生效窗口同时注入
- **WHEN** 事故时间窗因 max_window 被截断
- **THEN** system 提示词同时包含 requestedWindow 原始结束时间与生效窗口截断后的结束时间

### Requirement: 告警摘要字段与 400 错误引导
系统 SHALL 在 `query_alerts` 的摘要中保留 metric、value、threshold、scale、endsAt 字段；工具网关返回 400 时 SHALL 在错误信息中提示模型将时间参数 start/end 留空由后端按事故时间窗注入。

#### Scenario: 告警摘要保留结构化字段
- **WHEN** 网关返回含 metric/value/threshold/scale/endsAt 的告警条目
- **THEN** 摘要化后的告警条目仍包含这些字段

#### Scenario: 400 错误提示时间参数留空
- **WHEN** 工具网关返回 HTTP 400
- **THEN** 观察文本包含 400 状态与「时间参数留空由后端注入」的引导

### Requirement: 资源故障判据使用窗口峰值与相对基线
诊断提示词与 `get_service_state` 摘要 SHALL 采用窗口峰值与相对基线作为 CPU/内存类故障判据：系统提示词 MUST 要求模型对照事故窗口内目标服务 CPU 峰值与其他服务峰值中位数/相对倍数，并检查容器内存与 tmpfs/shmem 峰值，不得仅因绝对 CPU 使用率未超阈值、查询当刻状态正常或 JVM 内存/GC 正常就排除 `cpu` / `memory`；工具摘要 MUST 展示 `cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio`、`containerMemoryPeakMb`、`containerShmemPeakMb`、`containerMemoryLimitMb` 字段；缺失字段 MUST 引导模型写入 `not_obtained`，MUST NOT 作为资源正常的排除依据。

#### Scenario: 提示词包含相对基线与容器内存判据
- **WHEN** 构造初始 messages
- **THEN** system 提示词包含按窗口峰值与跨服务相对基线判断 CPU、按容器内存/shmem 判断 memory、以及缺失字段写入 `not_obtained` 的明确指引

#### Scenario: 服务状态摘要保留新增证据字段
- **WHEN** 网关返回含 `cpuWindowPeakPercent=55.0`、`cpuRelativeRatio=2.75`、`containerShmemPeakMb=60.0` 的服务状态
- **THEN** 工具观察摘要包含这些字段及其数值，不只保留 `cpuPercent` 与 `memoryMb`

### Requirement: CPU 主判据使用容器级 CPU 指标

诊断提示词与 `get_service_state` 摘要 SHALL 以容器级 CPU 指标作为 CPU 类故障的主判据：系统提示词 MUST 要求模型优先查看 `containerCpuSaturationPeakPercent`、`containerCpuUsagePeakCores`、`containerCpuQuotaCores`、`containerCpuThrottledRatioPercent` 以及跨服务相对基线 `containerCpuPeerMedianPeakCores` / `containerCpuRelativeRatio`，并允许使用 `query_metrics` 查询容器 CPU 指标；工具摘要 MUST 展示上述 6 个字段。JVM `process_cpu_usage` 相关字段（`cpuPercent`、`cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio`）MUST 仅作为辅助证据，MUST NOT 作为 CPU 故障主判据或据此排除 `cpu`。容器 CPU 字段缺失时提示词 MUST 引导模型写入 `not_obtained`，MUST NOT 把缺失当作 CPU 正常或据此排除 `cpu`。

#### Scenario: 提示词以容器 CPU 为主判据
- **WHEN** 构造初始 messages
- **THEN** system 提示词包含容器级 CPU（饱和率、用量峰值、配额、节流占比、跨服务相对基线）为主判据、JVM `process_cpu_usage` 仅辅助且不得作为主判据的明确指引

#### Scenario: 服务状态摘要包含容器 CPU 字段
- **WHEN** 网关返回含 `containerCpuUsagePeakCores=0.68`、`containerCpuQuotaCores=0.7`、`containerCpuSaturationPeakPercent=97.14`、`containerCpuThrottledRatioPercent=78.5` 的服务状态
- **THEN** 工具观察摘要包含这些字段及其数值，且同时保留 JVM 辅助字段

#### Scenario: 容器 CPU 缺失写入未获取
- **WHEN** 服务状态中的容器 CPU 字段为 null
- **THEN** 工具观察显示缺失/未获取，提示词要求模型写入 `not_obtained` 而不是当作正常
