# Design: 诊断输入契约对齐

## Context

动机见 `proposal.md`。约束与现状（只列影响设计的关键事实）：

- 控制面是 Java 17 / Spring Boot（`apps/console`），适配器无状态、每次调用只读不可变 `ConnectorContext`；既有结果信封 `Query.QueryResult` 与溯源 `Provenance` 已有兼容性包袱（构造器、工厂与 300+ 单测），本变更只做加法。
- Agent 是 Python 工具循环（`apps/agent`），工具经 `POST /api/agent/tools/{tool}` 访问连接器能力，已有 `provenance` 白名单与证据账本。
- 数据面每个服务的 `app.log` 是 JSON 行，含 `timestamp/level/service/traceId/spanId/parentSpanId/spanName/durationMs/errorType` 等字段；Fluent Bit 以 `{job="cascade-fault-lab", service="<svc>"}` 流标签把整行 JSON 推入 Loki；Loki 配置 `max_entries_limit_per_query: 5000`、`retention_period: 168h`。
- `cascade-fault-lab/scripts/trace_rebuild.py` 定义了调用链重建口径：按 `(traceId, spanId)` 取信息最全 span、过滤 `/actuator/`、按 `traceId` 聚合、`durationMs` 取最大、`hasError` 为任一 `errorType` 非空、`services` 去重。
- 本机 Docker 当前未运行，本地 Loki / Prometheus / Alertmanager 不可用；单测以 `com.sun.net.httpserver.HttpServer` 桩验证，端到端验证需先启动本地 Loki 与隧道。
- 数据面采集器在 Loki 停摆期间以文件缓冲重试，恢复链路后历史窗口可能不完整，端到端验证需如实记录这一限制。

## Goals / Non-Goals

**Goals:**

- 把告警语义字段、事故时间窗、组织隔离、配置回退与真实 trace 取数接入既有连接器与工具契约，且每条行为有可执行单测。
- 删除全部 Mock 骨架适配器、孤儿 trace 拓扑实现与 `"sampleDir"` 残留，使契约只描述真实数据链路。
- 保持既有结果信封与构造器兼容，新增字段只做加法；不破坏前端与 Python 的既有解析。

**Non-Goals:**

- 不改数据库表结构；不重建评测 runner 或诊断提示词策略。
- 不新增第三方依赖（Loki 查询用 JDK `HttpClient`，与既有 Loki 适配器一致）。
- 不把 trace 接到 Jaeger/OTel 等新后端；不改变 `capture_window.sh` 的取证逻辑与样本目录格式（仅移除 trace 对它的依赖）。
- 不接真实 LLM 费用评测；本变更门禁不调用大模型。

## Decisions

### 1. 告警字段结构化（解析层 + 诊断负载）

- `AlertPayloadParser.NormalizedAlert` 扩展语义字段：`metric`、`value`、`threshold`、`scale`、`endsAt` 与关键 `labels`；保留旧参构造器（新字段为空）以免打断既有调用与测试。
- `parse` 对 Alertmanager 聚合格式遍历全部 `alerts[]` 返回列表，而不是只取 `[0]`：`metric/threshold/scale` 取 `labels`，`value` 优先 `labels.value` 再取 `annotations.value`，`scale` 缺省 1；数值规则为 `value = 原始值 × scale`，**`threshold` 不乘 `scale`**（实验床 `lab-rules.yml` 的 threshold 已是毫秒值，scale 只作用于 value 注解）；`endsAt` 零值（年份 < 2000）或早于 `startsAt` 视为 `null`；`startsAt/endsAt` 沿用既有 `OffsetDateTime` 归一为本地时间。扁平格式继续走 `fromFlatMap`。
- `DiagnosisRunService.buildPayload` 对每条告警的 `rawPayload` 调用解析器得到结构化条目，按「告警名 + 服务名」→ 告警名 → 第一条匹配，并把 `alert_name/service/metric/value/threshold/scale/starts_at/ends_at/severity/status/summary/labels` 写入诊断负载；不再读取 `raw_payload` 顶层扁平键。
- 备选（否决）：给 `alert` 表加结构化列。否决理由：需要库表迁移且原始负载仍要保留，读时解析即可满足需求。

### 2. 事故时间窗注入与溯源扩展

- 注入位置放在 `AgentToolController`（工具网关是唯一同时知道 `incidentId` 与 capability 的位置），而不放到各适配器：适配器保持无状态，且 `deploy/topology` 等非时间序列能力不受影响。
- 计算：显式 `start/end` 保留并标 `timeRangeSource=model`；缺失且 `incidentId` 有效时读 `incident.started_at/resolved_at`，`rawEnd = resolved_at ?? now`，`requestedWindow = [started_at - preMargin, rawEnd + postMargin]`，`cap = started_at + maxWindow`；当 `rawEnd > cap` 时 `effectiveWindow = [started_at - preMargin, cap + postMargin]` 并标 `windowClamped=true`、`clampReason=max_window`，否则 `effectiveWindow = requestedWindow`；标 `timeRangeSource=incident`。配置键 `agent.timeWindow.{preMarginSeconds=60, postMarginSeconds=60, maxWindowSeconds=600}` 由 `ProjectConfig` 读取。
- 只对 `metrics.query/logs.search/trace.query/alerts.query` 注入；`service.state/deploy.history/service.topology` 不注入（保持默认语义）。无显式时间也无事故上下文时 `timeRangeSource=default`，既有默认回看不变。
- 校验：`AgentToolController` 与 `ConnectorController` 的 `parseTime` 统一支持 `OffsetDateTime`（带 `Z` / 偏移）与本地 `LocalDateTime`，带偏移按系统时区归一并返回 400（`IllegalArgumentException` → `GlobalExceptionHandler`）；`start > end`、时间晚于当前超过 60 秒同样 400。
- 数据结构：`Query.QueryRequest` 增加可选 `Query.TimeWindow` 元数据（`requestedStart/requestedEnd/effectiveStart/effectiveEnd/source/clamped/clampReason`），保留既有兼容构造器；`Provenance` 增加 `timeRangeSource/requestedWindow/effectiveWindow/windowClamped/clampReason`，`QueryResult` 增加 `notObtained/notObtainedReason` 与工厂 `notObtained(source, reason, message)`（保留现有构造函数重载）。
- 保留期：`ConnectorService` 在调用适配器前检查生效窗口——`metrics.query` 用 `retention.metricsHours`，`logs.search` 与 `trace.query` 用 `retention.logsHours`（默认均 168）；窗口结束早于 `now - hours` 时直接返回 `notObtained(source, "retention_exceeded", 说明)`，不向数据源发请求；`alerts.query` 查控制面数据库，不套用数据源保留期。
- 溯源填充仍在 `ConnectorService.runWithProvenance`：按 `Query.TimeWindow` 写请求/生效窗口与来源；`timeRange/timeRangeDefaulted` 保留以兼容既有前端与测试。

### 3. 清理输出契约残留

- 删除 `SkeletonAdaptersConfig`（三个 `@Bean`）与 `SkeletonConnectorAdapter`（含 `type=trace` 的 `@Component`）；`ConnectorRoutingService.view` 在 `available` 与 `instances` 跳过 `mock()==true` 的适配器；`ConnectorService.executeRoute` 的 `auto` 分支只选 `!mock()` 的候选，删掉「无真实适配器回退 Mock」分支，无候选时返回失败结果。
- 删除孤儿 `TraceTopologyService` 及其测试；删除 `TopologyView.sampleDir` 字段、前端 `forensics.ts` 的 `sampleDir`、`TopologyPanel.vue` 的样本目录分支与相关 fixture/测试。
- 前端 `connector.ts` 清理指向已删骨架适配器的类型（`trace/service-state/deploy-history/alert-source/service-catalog`）；保留仍存在的类型（如 `github` 按实际注册情况核对）。
- 受影响既有测试在对应步骤同步修改：删 `SkeletonConnectorAdapterTest`、`TraceTopologyServiceTest`；改 `CapabilityContractProvenanceTest`（不再断言 `alert-source` 骨架，预检目标改用真实适配器）、`ConnectorServiceTest`（原 `queryOnMockCapabilityIsMarkedMock` 改为断言失败结果）、`ReportControllerTest` 构造参数、前端 fixture。

### 4. 告警查询组织隔离

- `AlertMapper.selectCluster` 增加 `orgId` 参数（`@Param("orgId")`），XML `selectCluster` 加 `AND i.org_id = #{orgId}`；`AlertFunnelService.clusterAlerts` 传 `incident.getOrgId()`（为空回落默认组织），`AlertHistoryConnectorAdapter` 传 `context.orgId()`。单测更新 `AlertFunnelServiceTest` 的 mock 参数并补跨组织断言。

### 5. parseTime 统一与 SSH 回退

- 两个控制器的时间解析统一走 `OffsetDateTime.parse`（本地时间失败再回退 `LocalDateTime.parse`），归一为 `ZoneId.systemDefault()` 本地时间，非法格式抛 `IllegalArgumentException`。
- `ProjectConfig.dockerSshTarget()` 回退链补齐为：`datasources.docker.sshTarget` → `topology.discovery.sshTarget` → `capture.sshTarget`；`ConnectorService.initialConfig` 对 `docker-state/docker-deploy` 继续调用该方法，使新组织在未配 topology 时也能取到 `capture.sshTarget`；同时对 `log-trace` 返回 `{"baseUrl": projectConfig.lokiBaseUrl()}`。

### 6. get_trace 从 Loki 真实重建（`log-trace`）

- 适配器保持类型 `log-trace`、能力 `trace.query`，切断 `SampleResolver` 与 `IncidentMapper` 依赖，不再读取任何本地 `traces.json`。配置字段：`baseUrl`（必填，内置同步用 `datasources.loki.baseUrl` 补）、`tenant`、`bearerToken`、`extraSelector`（默认 `job="cascade-fault-lab"`）；复用 Loki 适配器的请求头、LogQL 构造与脱敏逻辑（抽出包内共享辅助，既有 `LokiConnectorAdapterTest` 的对外行为不变）。
- **选择器不按 service 收窄**：调用链跨多个服务，只在网关/适配器内按 `extraSelector`（实验床作业标签）查询全部服务日志，重建后再用 `service` 过滤「包含该服务的 trace」；提供 `traceId` 时校验 `[A-Za-z0-9_-]+` 后追加行过滤 `|= "<traceId>"`，并始终过滤 `spanName` 含 `/actuator/` 的行。
- 翻页：`query_range` 使用 `direction=forward`、单页 `limit=5000`（Loki 上限），单页满额时以最后一条纳秒时间戳 + 1 作为下一页 `start`，直到 `end` 或累计读取行数达到 `trace.maxLines`（默认 20000）；触顶时 `truncated=true` 且 `provenance.partial=true`、`partialReason` 说明行数上限。
- 重建（新增纯函数 `LokiTraceRebuilder` 便于单测）：解析 JSON 行取 `traceId/spanId/parentSpanId/service/spanName/durationMs/errorType/timestamp`，无效行跳过；`(traceId, spanId)` 去重取 score 最高（有 durationMs、有 errorType、有 spanName 依次优先，与 `trace_rebuild.py` 一致）；按 `traceId` 聚合：`spanCount` 为去重 span 数，`durationMs` 取最大数值，`hasError` 任一 `errorType` 非空，根 span 为 `parentSpanId` 为空或父不在集合中（排除自环），展示 `service` 取根 span 中 `timestamp` 最早者的 service（缺失回退 `services` 首个）；按 `durationMs` 倒序再按 `traceId`，`matchCount` 为过滤后 trace 总数，超过 `limit` 截断。
- 探活：`probe` 请求 `{baseUrl}/ready`；`describeQuery` 返回 LogQL 选择器（不含 baseUrl/token）。失败语义：未配 `baseUrl` → 失败「未配置 Loki 地址」；不可达/超时/非 200 → 可读失败并脱敏令牌；查询成功但 0 条 span → 空列表且 `mock=false`；超保留期由 `ConnectorService` 统一返回 `not_obtained + retention_exceeded`。
- 备选（否决）：读本地 `server-data-live` 样本（绑死机器且无法覆盖实时事故）；查询受限 `service` 选择器（会漏掉其他服务上的 span）。

### 7. Python 透传与账本

- `tools.py`：`_provenance_of` 白名单新增 `timeRangeSource/requestedWindow/effectiveWindow/windowClamped/clampReason/notObtained/notObtainedReason`；`_call_gateway` 在摘要后保留 `provenance`，并在网关结果带 `notObtained` 时把 `notObtained/notObtainedReason` 写入摘要；各 `_summarize_*` 在固定键中保留未获取标注但不伪造数据。
- `evidence_ledger.py`：`_locator` 优先用 `provenance.effectiveWindow`（缺省退回 `timeRange`）与 `query`；工具观察 `notObtained=true` 时以 `not_obtained` 立场记录并带原因。
- `context.py`：`render_alerts` 已读取 `alert_name/service/metric/value/threshold/status`，仅需核对其与新的结构化负载字段对齐（缺失字段标注未知、不猜测），不读取顶层扁平键。
- 备选（否决）：在 Python 侧重算时间窗或单位换算。否决理由：同一规则两处实现会分叉，网关与解析层是唯一口径。

### 8. 实施顺序与门禁

按「先减后加、每步可验证」执行：1) 删骨架/孤儿/sampleDir 与 auto 不回退 Mock → 2) 告警组织隔离 → 3) parseTime 与 SSH 回退 → 4) 时间窗注入 + Provenance/QueryResult 扩展 + 保留期 → 5) 告警结构化 + buildPayload → 6) trace 走 Loki → 7) Python 透传与账本 → 8) 全量门禁（Java/前端/Python/OpenSpec）+ README/VERIFICATION + 归档提交。每步先补/改单测再改实现，跑相关测试与全量回归。

## Risks / Trade-offs

- 本地 Loki 未运行、采集器在缓冲重试 → 端到端验证前需先启动本地 Docker（Loki）与 `ops-monitoring/tunnel.ps1`；验证文档如实记录，单测用 HttpServer 桩覆盖协议与错误分支。
- 满载 10 分钟窗口日志可达数万行，受 Loki 单页 5000 与 `trace.maxLines` 20000 限制 → 截断时如实标注 `truncated/partial`；后续只调配置不改契约。
- Alertmanager 格式存在扁平/聚合两种与字段缺失 → 解析器双格式兼容、`scale` 缺省 1、`threshold` 不换算，并补双格式单测；改动前先用现有 `AlertPayloadParserTest` 回归。
- 移除 Mock 骨架后既有测试与前端类型引用失效 → 每步同步更新受影响测试与页面分支，步骤 1 先跑前端 typecheck 与 Java 定向测试再继续。
- 溯源/错误消息可能泄露配置与令牌 → 所有新增消息走脱敏，单测断言 `toString`、`provenance` 与错误消息不含 `bearerToken` / `baseUrl` 配置值。
- 直接调用连接器 API（非工具网关）没有事故时间窗注入 → 行为保持不变（显式时间或数据源默认），工具网关才是诊断入口；在 README 说明。

## Migration Plan

- 无数据库迁移。控制面重启时 `syncBuiltins` 只补齐 `connector` 缺失配置键（`log-trace` 补 `baseUrl`，`docker-state/docker-deploy` 在项目配置提供 `capture.sshTarget` 时补 `sshTarget`），不覆盖已有配置键；新组织初始化直接使用新回退链。演示/测试组织的 `{}` 配置在重启后自动补全，若项目配置未提供任何 SSH 目标则查询返回可读配置错误。
- 前端需重新构建静态资源；Python 无迁移。回滚方式为回退该变更提交并重启控制面，无数据遗留。

## Open Questions

当前无阻塞未知项。`trace.maxLines` 的默认值（20000）与 `maxWindow`（10 分钟）可依据端到端实测结果通过配置调整，不需要改动规格与代码结构。
