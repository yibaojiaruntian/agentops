# 验证报告：诊断输入契约收敛（diagnosis-input-contract）

验证时间：2026-12-24 下午。费用：0 元（不调用大模型）。

## 1. 变更摘要（按任务步骤）

- **步骤 1 清理输出契约残留**：删除 `SkeletonAdaptersConfig`、`SkeletonConnectorAdapter` 及测试、`TraceTopologyService` 及测试；`ConnectorService` 的 `auto` 不再回退 Mock，`ConnectorRoutingService` 的 `available`/`instances` 过滤 `mock=true`；`TopologyView` 与前端移除 `sampleDir`，前端删除骨架能力类型与「未接真实源」分支。
- **步骤 2 告警组织隔离**：`AlertMapper.selectCluster` 增加 `orgId` 并在 XML 加 `i.org_id = #{orgId}`；`AlertFunnelService.clusterAlerts` 传事故组织（空回落默认组织），`AlertHistoryConnectorAdapter` 传 `context.orgId()`；修正告警截断判定为过滤后命中数超过 limit。
- **步骤 3 时间解析与 SSH 回退**：新增 `TimeParsing` 统一解析带偏移（`Z`/`+08:00`）与本地 ISO-8601、校验 `start>end` 与未来 60 秒；`AgentToolController` 与 `ConnectorController` 复用；`ProjectConfig.dockerSshTarget()` 回退链补 `capture.sshTarget`。
- **步骤 4 事故时间窗注入与溯源/保留期**：`Query` 增加 `TimeWindow`、`Provenance` 增加时间窗来源/请求窗口/生效窗口/截断字段、`QueryResult` 增加 `notObtained/notObtainedReason` 与工厂；`ProjectConfig` 读取 `agent.timeWindow`、`retention`、`trace.maxLines`（模板同步默认值）；`AgentToolController` 实现事故时间窗注入（仅 4 个时间能力）、非法时间 400、事故不存在 404；`ConnectorService.runWithProvenance` 写新溯源字段并按保留期返回 `retention_exceeded`（`alerts.query` 不套用）。
- **步骤 5 告警字段结构化**：`AlertPayloadParser` 遍历 `alerts[]` 并从 `labels/annotations` 提取 `metric/value/threshold/scale/startsAt/endsAt`（`value` 乘 `scale`、`threshold` 不乘、`endsAt` 零值/早于 `startsAt` 视为空）；`DiagnosisRunService.buildPayload` 改用结构化字段并按「告警名+服务→告警名→第一条」匹配；`context.py` `render_alerts` 按结构化字段渲染，缺失标未知，不读旧扁平键。
- **步骤 6 get_trace 从 Loki 真实重建**：抽出 `LokiSupport`（请求头/LogQL/脱敏）并被 `loki` 适配器复用；新增纯函数 `LokiTraceRebuilder`（去重取最全、过滤 `/actuator/`、按 trace 聚合与根 span 服务、按耗时倒序）；重写 `LogTraceConnectorAdapter`（`query_range` forward 游标分页，单页 5000、`trace.maxLines` 默认 20000 触顶标 `truncated`+`partial`，不读样本 `traces.json`，`probe /ready`，错误脱敏）；`log-trace` 初始配置取 `datasources.loki.baseUrl` 并经 `mergeMissingConfig` 补齐不覆盖已有键；`ConnectorConfigSchemas` 补充 `baseUrl/tenant/bearerToken/extraSelector` schema。
- **步骤 7 Python 透传与账本**：`tools.py` 的 `_provenance_of` 白名单新增 7 个字段，`_call_gateway` 保留 `notObtained/notObtainedReason`；`evidence_ledger.py` 的 `_locator` 优先 `effectiveWindow`（缺省回退 `timeRange`）、追加 `notObtained=原因`，`notObtained=true` 的工具观察强制记为 `not_obtained` 立场并保留 `not_obtained_reason`。

## 2. 全量门禁

| 门禁 | 结果 |
| --- | --- |
| Java `mvn -q clean test` | **386 tests passed**（58 个测试类，failures 0 / errors 0 / skipped 0） |
| 前端 `npm run typecheck` | exit 0 |
| 前端全量 `vitest run` | **20 files / 189 tests passed** |
| Python `uv run ruff check .` | All checks passed! |
| Python `uv run pytest -q` | **108 passed** |
| `openspec validate --all --strict` | **19 passed, 0 failed** |
| `git diff --check` | exit 0（仅 LF/CRLF 提示） |

## 3. 端到端实测（2026-12-24 16:57~17:00，控制台 8088）

环境：启动 Docker Desktop，`docker compose -f agentops/infra/logging/docker-compose.yml up -d` 拉起本地 `ops-loki`（`127.0.0.1:13100`，`/ready` 返回 `ready`）；启动 SSH 隧道 `-L 127.0.0.1:19090:127.0.0.1:9090 -R 127.0.0.1:3100:127.0.0.1:13100 root@118.31.111.236`（19090 与服务器 3100 反向端口均监听）；控制台以新打包 jar 启动（`/api/health` 返回 `status=UP, dbConfigured=true`）。

### 3.1 事故与流量

- 向 `POST /api/webhook/alertmanager` 发送 Alertmanager 聚合格式告警（`labels: alertname=InputContractE2E, service=user-service, metric=process_cpu_usage, threshold=350, scale=1000`，`annotations.value=0.35`，`startsAt` 为当前 UTC，`endsAt=0001-01-01T00:00:00Z`）：返回 `incidentId=9011`、`startedAt=2026-12-24 16:58:36`、`merged=false`。
- 首次对 `product-service` 的探测因已有活动事故合并进 9007（`merged=true`，告警 9122），说明同服务合并规则正常。
- 经 SSH 在服务器执行 `curl http://localhost:8080/api/user/1` 4 次均返回 200，约 4 秒后 Loki 可按 `{job="cascade-fault-lab"} |= "/api/user"` 查到对应 span 日志。

### 3.2 工具网关实测（请求均带 `X-Incident-Id: 9011`，除注明外）

| 工具 | 请求 | 结果 |
| --- | --- | --- |
| `get_trace` | `{"service":"user-service"}` | `source=log-trace`、`mock=false`、`traceCount=4`；样本 `{"traceId":"a93180751e301963","service":"gateway-service","spanCount":2,"durationMs":324,"hasError":false}`；溯源 `timeRangeSource=incident`、`requestedWindow=effectiveWindow=2026-12-24T16:57:37 ~ 16:59:50`、`windowClamped=false` |
| `query_metrics` | `{"service":"user-service","metric":"process_cpu_usage"}` | `source=prometheus`、`seriesCount=1`；溯源含 `timeRangeSource=incident`、`requestedWindow/effectiveWindow`、`windowClamped=false`、`notObtained=false`；PromQL `process_cpu_usage{service="user-service"}` |
| `query_logs` | `{"service":"user-service"}` | `source=loki`、`matchCount=32`；溯源 `timeRangeSource=incident`、`effectiveWindow=2026-12-24T16:57:37 ~ 16:59:59`、`notObtained=false` |
| `query_alerts` | `{"service":"user-service"}` | `source=alert-history`、`alertCount=1`（`InputContractE2E`）；溯源 `timeRangeSource=incident`、`notObtained=false` |
| `get_topology` | `{"service":"user-service"}` | `source=service-topology`、`nodeCount=7`；溯源 `timeRangeSource=default`、`timeRange=默认窗口`、`timeRangeDefaulted=true`（**不注入事故时间窗**） |

### 3.3 时间窗边界与错误分支

- **模型显式时间窗优先**：`query_metrics` 显式传 `start=2026-12-24T16:54:10`、`end=2026-12-24T16:59:10` → 溯源 `timeRangeSource=model`、`effectiveWindow=2026-12-24T16:54:10 ~ 2026-12-24T16:59:10`、`windowClamped=false`。
- **超过最大窗口截断**：`query_metrics` 带 `X-Incident-Id: 9009`（`started_at=2026-12-22 00:57:07`、`resolved_at=2026-12-22 08:57:53`）→ `requestedWindow=2026-12-22T00:56:07 ~ 2026-12-22T08:58:53`，`effectiveWindow=2026-12-22T00:56:07 ~ 2026-12-22T01:08:07`，`windowClamped=true`，`clampReason=max_window`。
- **超出保留期**：`query_logs` 显式 `start=2026-12-10T00:00:00`、`end=2026-12-10T01:00:00` → HTTP 200，`notObtained=true`、`notObtainedReason=retention_exceeded`、`error=查询时间窗超出数据源保留期（保留最近 168 小时）`、`matchCount=0`；溯源 `latencyMs=0`（未调用适配器）且含 `notObtained=true`、`notObtainedReason=retention_exceeded`。
- **倒置区间**：`start=2026-12-24T10:00:00`、`end=2026-12-24T09:00:00` → HTTP 400，`{"code":40001,"message":"结束时间早于开始时间"}`。
- **未来时间**：`start=2026-12-25T10:00:00`、`end=2026-12-25T11:00:00` → HTTP 400，`{"code":40001,"message":"开始时间晚于当前时间超过 60 秒"}`。

### 3.4 组织隔离与新组织核对

- **告警查询组织隔离**：临时在组织 2 插入事故 9013 与告警 `Org2OnlyAlert`（服务 `user-service`、同时间窗）；经工具网关 `query_alerts` 带 `X-Incident-Id: 9011`（组织 1）返回 `InputContractE2E, ServiceP95LatencyHigh`（不含 `Org2OnlyAlert`），带 `X-Incident-Id: 9013`（组织 2）返回 `Org2OnlyAlert`（不含组织 1 告警）；验证后已删除临时事故与告警（残留计数 0）。
- **新组织路由与连接器**：临时注册用户创建新组织，`GET /api/connectors/routes` 返回 7 项能力：`metrics.query=prometheus`、`logs.search=loki`、`trace.query=log-trace`、`service.state=docker-state`、`deploy.history=docker-deploy`、`alerts.query=auto`、`service.topology=auto`；`available` 仅含真实适配器（`prometheus`、`loki|ssh-log|logfile`、`log-trace`、`docker-state`、`docker-deploy`、`alert-history`、`service-topology`），**无骨架 Mock 适配器**；连接器列表 8 个内置实例。验证后已清理临时用户/组织/连接器/路由/拓扑数据（各表残留 0）。
- 本次实测保留事故 9011 与其告警 9123 作为记录（同首次探测合并进 9007 的 9122 保留）。

## 4. 已知限制

- 服务器采集器经 Fluent Bit 缓冲与反向隧道推送存在秒级延迟：实测发送业务请求后约 4 秒 Loki 可查；采集器或隧道中断期间的历史窗口可能不完整（Loki 仅包含已推送日志）。
- `get_trace` 过滤 `spanName` 含 `/actuator/` 的噪声行：无业务流量时 `traceCount=0` 属预期；`trace.maxLines` 触顶标 `truncated=true`/`partial=true` 的行为由 `LogTraceConnectorAdapterTest` 的 HttpServer 桩（maxLines=2）验证，端到端未构造 20000 行数据。
- 端到端仅验证工具网关与采集/查询链路，未触发真实大模型诊断（费用 0 元）。
- 新组织内置连接器数量为 8（Prometheus/Loki/LogFile/SshLog/LogTrace/容器状态/部署历史/GitHub Mock）；`organization-auth` 规格中「10 个内置连接器」为历史口径（Mock 连接器已在前序变更移除），本变更未调整连接器清单数量。
