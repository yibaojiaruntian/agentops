# Tasks

## 1. 清理输出契约残留（步骤 1）

- [x] 1.1 删除 `SkeletonAdaptersConfig` 与 `SkeletonConnectorAdapter`（含 `Component` 的 type=trace），移除 `ConnectorService.executeRoute` 的 `auto` 回退 Mock 分支（无真实适配器候选时返回失败），并在 `ConnectorRoutingService.view` 的 `available` 与 `instances` 跳过 `mock()==true` 适配器；更新 `ConnectorServiceTest`（原 `queryOnMockCapabilityIsMarkedMock` 改为断言失败结果）与 `CapabilityContractProvenanceTest`（去掉 `alert-source` 骨架断言），运行 `mvn -Dtest="ConnectorServiceTest,CapabilityContractProvenanceTest,ConnectorRoutingServiceTest" test` 通过
- [x] 1.2 删除孤儿 `TraceTopologyService` 与其测试；删除 `TopologyView.sampleDir` 字段、前端 `forensics.ts` 的 `sampleDir`、`TopologyPanel.vue` 样本目录分支及 fixture/测试，更新 `ReportControllerTest` 构造参数与其他引用点；运行相关 Java 测试与 `vitest` 通过
- [x] 1.3 清理前端 `types/connector.ts` 中指向已删骨架适配器的类型（`trace/service-state/deploy-history/alert-source/service-catalog`）及依赖这些类型的界面分支/测试，其余适配器类型按实际注册状态保留；运行 `npm run typecheck` 与 `vitest` 通过
- [x] 1.4 在本机 `user.project.json` 与新组织场景下核对 `GET /api/connectors/routes` 与连接器列表不再出现 Mock 适配器；运行 Java 全量测试 `mvn -q test` 与前端全量 `vitest` 通过

## 2. 告警查询组织隔离（步骤 2）

- [x] 2.1 `AlertMapper.selectCluster` 增加 `orgId` 参数并在 `AlertMapper.xml` 的 `selectCluster` 加 `AND i.org_id = #{orgId}`；`AlertFunnelService.clusterAlerts` 传事故 `org_id`（为空回落默认组织），`AlertHistoryConnectorAdapter` 传 `context.orgId()`；更新 `AlertFunnelServiceTest` 与新增组织隔离断言，运行 `mvn -Dtest="AlertFunnelServiceTest,AlertHistoryConnectorAdapterTest" test` 通过

## 3. 时间解析与 SSH 回退（步骤 3）

- [x] 3.1 `AgentToolController.parseTime` 与 `ConnectorController.parseTime` 统一支持带偏移 ISO-8601（`Z` / `+08:00`）并按服务器时区归一为本地时间，非法格式返回 400；补两个控制器的单测（带偏移、本地时间、非法格式），运行对应测试通过
- [x] 3.2 `ProjectConfig.dockerSshTarget()` 回退链补齐 `capture.sshTarget`（`datasources.docker.sshTarget` → `topology.discovery.sshTarget` → `capture.sshTarget`），确认 `ConnectorService.initialConfig` 对 `docker-state/docker-deploy` 使用该回退链并使新组织 SSH 配置非空；补 `ProjectConfig` / `ConnectorServiceTest` 断言，运行对应测试通过

## 4. 事故时间窗注入与溯源/保留期（步骤 4）

- [x] 4.1 `Query` 增加 `TimeWindow` 元数据（请求/生效窗口、来源、截断与原因）并保留既有兼容构造器；`Provenance` 增加 `timeRangeSource/requestedWindow/effectiveWindow/windowClamped/clampReason`；`QueryResult` 增加 `notObtained/notObtainedReason` 与 `notObtained` 工厂；补契约兼容与序列化测试，运行 `mvn -Dtest="CapabilityContractProvenanceTest,QueryContractTest" test` 通过
- [x] 4.2 `ProjectConfig` 新增 `agent.timeWindow.{preMarginSeconds=60,postMarginSeconds=60,maxWindowSeconds=600}` 与 `retention.{metricsHours=168,logsHours=168}` 读取并在配置模板/`application.yml` 增加默认键；补配置读取测试
- [x] 4.3 `AgentToolController` 实现时间窗注入（显式 `model` 优先；缺失时按 `X-Incident-Id` 对应事故 `started_at/resolved_at` 计算 `requestedWindow/effectiveWindow`，只对 `metrics.query/logs.search/trace.query/alerts.query` 注入，非时间能力不注入；`start>end`、未来超过 60 秒返回 400）；新增/更新 `AgentToolControllerTest` 场景（注入、显式优先、clamp 与 `clampReason`、非时间不注入、默认、非法 400），运行测试通过
- [x] 4.4 `ConnectorService` 在 `runWithProvenance` 写入新增溯源字段，并在调用适配器前按 `retention.metricsHours/logsHours` 检查生效窗口，超期返回 `notObtained=true` 与 `retention_exceeded`（`alerts.query` 不套用数据源保留期）；补保留期与溯源测试，运行 `mvn -Dtest="ConnectorServiceTest,CapabilityContractProvenanceTest" test` 通过

## 5. 告警字段结构化（步骤 5）

- [x] 5.1 `AlertPayloadParser` 支持 Alertmanager 聚合格式：遍历 `alerts[]` 返回全部条目，从 `labels/annotations` 提取 `metric/value/threshold/scale/startsAt/endsAt` 与关键标签，`value=原始值×scale`、`threshold` 不乘 `scale`、`endsAt` 零值或早于 `startsAt` 视为空，扁平格式保持兼容；更新 `AlertPayloadParserTest` 覆盖多条目遍历、单位换算、`endsAt` 规则与扁平兼容，运行测试通过
- [x] 5.2 `DiagnosisRunService.buildPayload` 改用结构化告警字段（按「告警名+服务名」→告警名→第一条匹配）并写入 `metric/value/threshold/scale/starts_at/ends_at/severity/status/summary/labels`，移除读取 `raw_payload` 顶层扁平键的逻辑；补 `DiagnosisRunServiceTest` 聚合格式与回退匹配用例，运行测试通过
- [x] 5.3 核对 `apps/agent` 的 `context.py` `render_alerts` 与结构化负载字段对齐（缺失字段标注未知、不读取顶层扁平键），补 Python 渲染测试并运行 `pytest` 对应用例通过

## 6. get_trace 从 Loki 真实重建（步骤 6）

- [x] 6.1 抽出 `LokiConnectorAdapter` 的请求头/LogQL 构造/脱敏辅助为包内共享工具并让 Loki 适配器复用它；运行 `mvn -Dtest="LokiConnectorAdapterTest" test` 保持通过
- [x] 6.2 新增纯函数 `LokiTraceRebuilder`：解析日志行为 span、`(traceId, spanId)` 去重取信息最全、过滤 `spanName` 含 `/actuator/`、按 `traceId` 聚合（`spanCount/durationMs/hasError/services`、根 span 服务、按耗时倒序）；新增 `LokiTraceRebuilderTest` 覆盖去重、过滤、聚合、根服务与排序，运行测试通过
- [x] 6.3 改造 `LogTraceConnectorAdapter`：去掉 `SampleResolver/IncidentMapper` 依赖与本地 `traces.json` 读取，按 `baseUrl/tenant/bearerToken/extraSelector`（默认 `job="cascade-fault-lab"`）查询 Loki `query_range`，`direction=forward` 游标分页（单页 5000、`trace.maxLines` 默认 20000 触顶标 `truncated/partial`），`traceId` 校验后追加行过滤，`service` 过滤在重建后应用，`probe` 请求 `/ready`，错误消息脱敏且未配 `baseUrl` 返回可读失败；重写 `LogTraceConnectorAdapterTest`（HttpServer 桩覆盖重建、过滤、翻页、触顶 partial、空结果、不可达/500、探活、令牌不泄露），运行测试通过
- [x] 6.4 `ConnectorService.initialConfig` 对 `log-trace` 返回 `{"baseUrl": projectConfig.lokiBaseUrl()}` 并确认既有配置由 `mergeMissingConfig` 补齐且不覆盖已有键；接入 `trace.query` 保留期判定；更新 `ConnectorServiceTest` 并在 `README` 记录 trace 走 Loki 重建的口径与 `trace.maxLines` 说明；运行 `mvn -Dtest="ConnectorServiceTest,LogTraceConnectorAdapterTest" test` 通过

## 7. Python 透传与账本（步骤 7）

- [x] 7.1 `tools.py` 的 `_provenance_of` 白名单新增 `timeRangeSource/requestedWindow/effectiveWindow/windowClamped/clampReason/notObtained/notObtainedReason`，`_call_gateway` 与各 `_summarize_*` 保留未获取标注与新增溯源字段；补工具摘要单测并运行 `pytest` 对应用例通过
- [x] 7.2 `evidence_ledger.py` 的 `_locator` 优先使用 `effectiveWindow`（缺省回退 `timeRange`）与查询描述，`notObtained=true` 的工具观察记为 `not_obtained` 立场并保留原因；补账本单测并运行 `pytest` 对应用例通过
- [x] 7.3 运行 Python 全量 `ruff check .` 与 `pytest -q` 通过

## 8. 全量门禁与收尾（步骤 8）

- [x] 8.1 运行全部门禁：Java `mvn -q test`（含新增用例）、前端 `npm run typecheck` 与全量 `vitest`、Python `ruff check .` 与 `pytest -q`、`openspec validate --all --strict`，全部通过
- [x] 8.2 启动本地 Docker（Loki 13100）与 `ops-monitoring/tunnel.ps1` 恢复采集链路，通过工具网关实测 `get_trace`（Loki 重建）、`query_metrics` / `query_logs` / `query_alerts`（事故时间窗注入、provenance 新字段、组织隔离）与 `get_topology`（不注入时间窗），把命令、结果与已知限制（采集器缓冲导致历史窗口可能不完整）写入 `VERIFICATION.md`
- [x] 8.3 更新 `README.md`（配置键、trace 口径、移除骨架与 sampleDir 说明），执行 `openspec archive diagnosis-input-contract --yes`，检查 `openspec validate --all --strict` 通过后提交（一个 change 一次提交）
