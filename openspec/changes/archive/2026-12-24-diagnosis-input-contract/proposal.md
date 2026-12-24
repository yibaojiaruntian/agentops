# Proposal: 诊断输入契约对齐（中台化后契约随迁）

## Why

连接器层与工具层中台化完成后，"告警 → 事故 → 诊断上下文 → 工具取证 → 日志/指标真实源"的输入契约没有随迁，真实数据取不到、取到也可能错位：

- 告警的 `metric`、`value`、`threshold`、`scale` 从未进入诊断上下文：Alertmanager 聚合格式里这些字段在 `alerts[0].labels` / `annotations`，而控制面构造诊断负载时只按顶层扁平键查找，永不命中；
- 事故时间窗未注入工具参数：模型不传 `start/end` 时 Prometheus 走 instant query、Loki 回看 1 小时、告警历史回看 1 小时，取证窗口与事故无关；
- 输出契约残留：三个骨架 mock 适配器与 `type=trace` 骨架仍注册在路由 `available` 列表，`auto` 可能回退到 mock；孤儿 `TraceTopologyService` 与恒为 null 的 `TopologyView.sampleDir` 及前端分支仍在；
- 告警查询没有组织隔离条件：告警历史连接器与告警漏斗的同簇告警查询不按 `org_id` 过滤；
- `parseTime` 不支持带偏移的 ISO-8601；`ProjectConfig.dockerSshTarget()` 回退链缺 `capture.sshTarget`，导致新组织 docker SSH 连接器配置为空；
- `get_trace` 绑死本地样本目录的 `traces.json`，但服务日志已含 `traceId/spanId/parentSpanId/durationMs/errorType` 并经采集器进入 Loki，真实调用链可以从 Loki 重建，不应 mock 或以 `not_obtained` 兜底。

## What Changes

- **告警字段结构化**：告警解析支持 Alertmanager 聚合格式并遍历 `alerts[]`，从 `labels`/`annotations` 稳定提取 `metric`、`value`、`threshold`、`scale`、`startsAt`/`endsAt` 与关键标签；单位换算 `value = 原始值 × scale`，`threshold` 不乘 `scale`；`endsAt` 零值或早于 `startsAt` 视为空。诊断负载改用结构化字段，不再读取 `raw_payload` 顶层扁平键。
- **事故时间窗注入**：工具网关保留模型显式 `start/end`；缺失时按事故 `started_at/resolved_at` 计算 `W(e) = [started_at - preMargin, min(resolved_at ?? now, started_at + maxWindow) + postMargin]` 并注入，默认 `preMargin/postMargin=60s`、`maxWindow=10min` 可配；超窗 clamp 并标 `windowClamped` 与 `clampReason`；只对 `metrics.query`、`logs.search`、`trace.query`、`alerts.query` 注入，`service.state`、`deploy.history`、`service.topology` 不注入；溯源新增 `timeRangeSource=model|incident|default`、`requestedWindow`、`effectiveWindow`、`windowClamped`、`clampReason`；非法格式、`start>end`、未来时间（超过 60 秒）返回 400；超保留期标注 `not_obtained` + `retention_exceeded`。
- **清理输出契约残留**：**BREAKING** 删除 `SkeletonAdaptersConfig` 三个 mock 注册与 `SkeletonConnectorAdapter`，路由可选列表与实例列表剔除 `mock=true` 适配器，`auto` 永不选 mock；删除孤儿 `TraceTopologyService`、删除 `TopologyView.sampleDir` 字段与前端样本目录分支及前端 mock 类型清单中的骨架类型。
- **告警查询组织隔离**：同簇告警与告警历史查询按组织过滤，告警漏斗使用事故所属组织。
- **时间解析与配置回退**：工具网关与连接器查询接口的时间解析统一支持带偏移 ISO-8601 并归一为本地时间；`dockerSshTarget` 回退链补 `capture.sshTarget`，保证新组织 SSH 类连接器配置非空。
- **get_trace 从 Loki 真实重建**：**BREAKING** `log-trace` 适配器不再读取本地样本目录的 `traces.json`，改为按 `trace_rebuild.py` 口径查询 Loki 日志并重建调用链（按 `(traceId, spanId)` 去重取最全、过滤 `/actuator/`、按时间游标分页、`trace.maxLines` 截断并标注 `truncated`/`partial`）；连通性探测请求 Loki `/ready`；Loki 未配置/不可达/无数据时如实返回错误、空结果或 `not_obtained`。
- **Python 透传与账本**：工具溯源白名单与摘要透传新增字段与 `notObtained`；证据账本定位标识优先使用查询描述与生效时间窗，未获取项记为 `not_obtained` 并保留原因；告警上下文按结构化字段渲染。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `alert-ingestion`：新增告警语义字段结构化解析与告警查询按组织隔离要求。
- `datasource-query`：新增事故时间窗注入、保留期未获取标注、调用链从 Loki 重建；修改溯源字段、调用链/服务状态查询与事故上下文透传；移除骨架占位要求。
- `connector-registry`：修改路由与能力矩阵的 Mock 回退表述；新增调用链重建连接器与连接器初始配置回退要求；移除骨架适配器注册要求。
- `diagnosis-orchestration`：工具网关注入事故时间窗并校验时间参数；诊断负载使用结构化告警字段。
- `agent-tool-loop`：工具与证据账本透传新增溯源与未获取字段；移除骨架 Mock 占位表述；告警上下文结构化呈现。
- `organization-auth`：业务数据组织隔离覆盖告警历史查询与告警漏斗。
- `incident-forensics`：告警漏斗按事故组织过滤；拓扑查询移除样本目录字段。

## Impact

- 代码：`apps/console`（`AlertPayloadParser`、`DiagnosisRunService`、`AgentToolController`、`ConnectorController`、`Query`、`ConnectorService`、`ConnectorRoutingService`、`LogTraceConnectorAdapter`、新增 `LokiTraceRebuilder`、`ProjectConfig`、`AlertMapper(.xml)`、`AlertHistoryConnectorAdapter`、`AlertFunnelService`、`TopologyService`，删除 `SkeletonAdaptersConfig`、`SkeletonConnectorAdapter`、`TraceTopologyService`、`SampleResolver` 在 trace 侧的依赖）；`apps/frontend`（`types/forensics.ts`、`TopologyPanel.vue`、`types/connector.ts` 与相关 fixture/测试）；`apps/agent`（`tools.py`、`evidence_ledger.py`、`context.py` 与相关测试）。
- 数据：无数据库表结构变更；既有 `log-trace` 连接器配置由内置同步的缺失键合并自动补 `baseUrl`。
- 配置：新增 `agent.timeWindow.{preMarginSeconds,postMarginSeconds,maxWindowSeconds}`、`retention.{metricsHours,logsHours}`、`trace.maxLines`；Docker SSH 目标回退到 `capture.sshTarget`。
- 依赖与费用：不新增第三方依赖；本变更门禁与本地验证不调用大模型，费用 0 元。
