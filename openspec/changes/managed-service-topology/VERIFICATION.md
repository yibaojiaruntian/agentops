# managed-service-topology 验证记录（2026-12-19）

## 一、实现内容

- **数据库与配置**：`infra/db/init.sql` 与 `schema-h2.sql` 新增 `topology_version` / `topology_node` / `topology_edge` / `topology_sync_state`；`ProjectConfig` 新增 `topologyDiscoveryEnabled()/topologySshTarget()/topologyRemoteCommand()/topologyExcludeNames()`，`project.template.json` 新增 `topology.discovery` 段。
- **模型与 Mapper**：新增 `TopologyVersion` / `TopologyNode` / `TopologyEdge` / `TopologySyncState` 与对应 Mapper 接口/XML。
- **`ManagedTopologyService`**：初始种子（6 业务节点 + 7 依赖边，version 1）；`current()` / `currentView()`；人工保存校验（至少一个节点、服务名正则与唯一、端点存在、禁自环/重复边、kind 合法、旧元数据继承）生成 `manual` 新版本；按事故 `startedAt` 取生效版本（早于全部版本取最早版本）；回滚复制生成 `rollback` 新版本。
- **部署发现与同步**：`DeploymentDiscovery` + `SshDockerDeploymentDiscovery`（本机 OpenSSH 只读执行配置命令，`BatchMode=yes`/`ConnectTimeout=6`/`LogLevel=ERROR`/15 秒超时，临时文件接收输出避免管道阻塞，非 0/超时/空结果抛错）；`TopologySyncService` 过滤 `excludeNames`（大小写不敏感）、新服务 `source=discovered, active=true, locked=false`、非手动且未锁定的消失节点 `active=false`、手动或锁定节点保留、依赖边全部保留、仅结构变化时生成 `deploy_sync` 新版本、无变化只更新同步状态、失败写 `last_status=failed` 并保留原拓扑、手动失败抛 `IllegalArgumentException`（400/40001）。同步事务使用 `noRollbackFor=IllegalArgumentException`，保证失败状态与种子在异常时仍落库。
- **调度与启动**：`TopologySchedulingConfig`（`@EnableScheduling @Profile("!test")`）+ `TopologySyncScheduler`（`initialDelay=20000, fixedDelay=60000`，内部检查 enabled）+ `TopologyBootstrap`（非 test profile 启动调用 `ensureSeed`）。
- **事故拓扑与漏斗**：`TopologyService` 改为 `ManagedTopologyService.resolveForIncident`，只输出 active 节点与两端均 active 的边，叠加根因/直接下游受影响/告警线索/健康状态；`TopologyView` 追加 `versionNo/versionSource/effectiveFrom`，`TopologyNode` 追加 `displayName/kind/active`，`TopologyEdge` 追加 `source`，统计字段置 0；无任何版本时返回原因「尚未配置服务拓扑，请在服务拓扑页维护或同步服务器部署」。`AlertFunnelService.downstreamServices` 改为读取受管拓扑 active 边，移除 `SampleResolver/TraceTopologyService` 依赖。
- **接口**：`TopologyController` 提供 `GET /api/topology/current`、`PUT /api/topology/current`、`GET /api/topology/versions`、`POST /api/topology/sync`、`POST /api/topology/versions/{id}/rollback`，统一信封；`effectiveFrom` 支持 `yyyy-MM-dd HH:mm:ss` 与 ISO 格式；非法参数 40001，版本不存在 40401。
- **前端**：新增 `types/topology.ts`、`api.topology` 封装、`pages/TopologyPage.vue`（当前版本与同步状态、节点/边草稿编辑、新增/删除、锁定/启用、备注、保存、同步服务器部署、历史版本、恢复此版本、加载/空/错误态）、路由 `/topology` 与侧栏「服务拓扑」；`TopologyPanel.vue` 展示版本徽标与版本信息，无统计时节点副标题展示节点类型、边 tooltip 展示来源，不可用提示指向服务拓扑页。
- **测试隔离**：`application-test.yml` 新增 `agentops.config: src/test/resources/test-config/project.template.json`（空配置），避免 Spring 测试读取本机含密钥的 `user.project.json`（此前 `AlertIngestionServiceTest` 因本地已配置飞书应用而由 mock 变为 feishu 失败）。

## 二、门禁与测试结果

| 门禁 | 结果 |
| --- | --- |
| `openspec validate --all`（归档前） | **14 passed / 0 failed**（13 specs + change `managed-service-topology`） |
| Java `mvn -q test` | **163 tests，0 failures，0 errors**（较上轮 142 增加 21 个） |
| Python `uv run ruff check .` / `uv run pytest -q` | All checks passed / **92 passed**（未改动，回归通过） |
| 前端 `npm run typecheck` | 退出码 0 |
| 前端 `npm run test` | **14 test files / 106 tests passed**（较上轮 12 files / 94 tests 增加 2 files / 12 tests） |
| 前端 `npm run build` | 成功（chunk >500kB 为既有警告） |
| `git diff --check` | 通过 |

新增 Java 用例（21）：

- `ManagedTopologyServiceTest`（6）：种子版本 1（6 节点 7 边）、人工保存生成版本 2 且继承旧 source/firstSeenAt、7 类非法草稿被拒且不产生版本、按事故时间选版本与早于全部版本回退最早版本、回滚生成 rollback 新版本、无版本时保存自动先种子。
- `TopologySyncServiceTest`（5）：发现新服务并过滤中间件（新增 discovered 节点、生成 deploy_sync 版本、再次同步无变化不生成版本并更新状态）、缺失的非手动非锁定节点下线而锁定/手动节点保留且边保留、重发现恢复 active、发现失败记录 failed 状态并保留拓扑、配置停用记录失败。
- `TopologyServiceTest`（2）：无版本返回明确不可用原因；受管版本过滤 inactive 节点与边、根因/下游/告警/健康标注、版本字段与统计字段为 0。
- `TopologyControllerTest`（8）：current 信封与字段、PUT 草稿与 `effectiveFrom` 解析、ISO 时间与缺省 note、非法草稿 40001、非法时间 40001、versions 列表、sync 成功与失败映射 400、rollback 成功与不存在 40401。

前端新增用例（12）：`topology.api.test.ts`（4：current/save/versions/sync/rollback 路径与错误）、`topology.page.test.ts`（7：概览与表格、新增节点与边保存 PUT 载荷、同步结果刷新、同步失败可读错误、恢复历史版本、加载失败重试、骨架屏与空态）、`forensics.page.test.ts` 增补受管拓扑版本/节点类型/边来源与不可用链接断言、`app.test.ts` 增补服务拓扑导航与路由。

## 三、本机运行态实测

1. 本地 MySQL 执行 `infra/db/init.sql`：`SHOW TABLES LIKE 'topology%'` 返回 `topology_edge / topology_node / topology_sync_state / topology_version`，执行前 `version_count=0`。
2. 重建并重启 Java 控制台 8088（使用环境变量 `AGENTOPS_CONFIG` 指向本机 user.project.json，避免带空格路径在 `Start-Process` 传参时被拆分）；启动日志：`受管拓扑就绪: 版本 v1 (source=seed)，节点 6 个，边 7 条`。
3. `GET /api/health` 返回 `status=UP, dbConfigured=true, agentReachable=true`。
4. `GET /api/topology/current`：versionNo=1、source=seed、note=初始实验床拓扑、6 节点 7 边；同步状态初始为空对象。
5. `GET /api/incidents/9007/topology`（无匹配 traces 样本的历史事故）：`available=true`、`versionNo=1`、`versionSource=seed`、`effectiveFrom=2026-12-19 21:57:29`、6 节点 7 边，product-service 因同簇告警标为 `suspect`，`spanCount=0`。
6. `POST /api/topology/sync`（真实 SSH 只读发现）：`discovered=[gateway-service, order-service, notify-service, payment-service, product-service, user-service]`，mysql/redis/rabbitmq/prometheus 被过滤；`changed=false, added=0, deactivated=0, reactivated=0`，`message=部署无结构变化（发现 6 个服务）`；随后 `GET /api/topology/current` 的 `sync.lastStatus=success`、`lastAttemptAt=lastSuccessAt=2026-12-19 21:57:49`。
7. 定时轮询：21:58:50 再次自动同步成功，`sync.lastAttemptAt/lastSuccessAt` 刷新为 `2026-12-19 21:58:50`，证明 60 秒轮询实际运行。
8. 人工保存与回滚（真实 MySQL）：`PUT /api/topology/current`（gateway-service displayName=Gateway，note=manual verification）返回 `versionNo=2, source=manual, gatewayDisplay=Gateway`；`GET /api/topology/versions` 返回 `v2:manual, v1:seed`；`POST /api/topology/versions/1/rollback` 返回 `versionNo=3, source=rollback, note=回滚到版本 v1, nodes=6, edges=7`；历史版本为 `v3:rollback, v2:manual, v1:seed`。
9. `GET /api/incidents/9007/funnel`：`stages={raw:1,stripped:0,candidate:0,candidateServices:0,pending:1}, conserved=true`（尚未诊断，不做剥离）。
10. 浏览器实测（内置 Browser，`http://localhost:5173`）：
    - `/topology`：显示当前版本/同步状态，节点表 6 行、依赖边表 7 行、历史版本表 3 行；`v3` 与「版本回滚」可见；无 console warn/error；`documentElement.scrollWidth=window.innerWidth=1280` 无横向溢出。
    - `/incidents/9007`：服务拓扑面板显示 `v1 · 初始种子` 与 `拓扑版本：v1（初始种子，生效于 ...）`，6 个 `.topo-node`，节点副标题展示「业务服务」类型，无 console 报错。
11. 费用：全程未调用真实 LLM，费用 0 元；SSH 仅执行 `docker ps --format '{{.Names}}'` 只读命令。

## 四、已知限制与未覆盖项

- 部署同步不自动生成或删除依赖边：新服务节点会自动出现，边需在服务拓扑页人工维护（`edge.source=trace` 仅预留，未实现 trace 自动建议）。
- 本轮未验证服务器容器真实上下线场景（不希望在毕设服务器上停业务容器），下线/恢复/锁定保护由 H2 集成测试覆盖；手动与定时同步的真实 SSH 成功路径已在本机验证。
- 本地 MySQL 因运行态验证保留 3 个版本（v1 seed、v2 manual 验证、v3 rollback 回滚到 v1 内容），当前拓扑内容与 v1 一致。
- 未实现 trace 统计叠加（`spanCount/selfDurationMs/callCount/totalDurationMs/avgDurationMs` 恒为 0，前端在无统计时展示节点类型与边来源）。