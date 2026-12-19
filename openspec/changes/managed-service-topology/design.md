# Design

## Context

- 现有拓扑链路：`ReportController.topology` → `TopologyService.of(incident, alertedServices)` → `SampleResolver.resolve(incident)`（`server-data-live` 下事件窗口 ±2 分钟）→ `TraceTopologyService.rebuild(traces.json)`。`AlertFunnelService.downstreamServices` 同样依赖样本拓扑。没有匹配样本时返回 `available=false`。
- 服务器 218.244.141.27 上 Docker Compose 运行 6 个业务容器（gateway/order/notify/payment/product/user-service）与 mysql/prometheus/rabbitmq/redis；控制面本机已具备通过 OpenSSH 免密只读执行 `docker ps --format '{{.Names}}'` 的条件。
- 参考 Backstage Software Catalog 的实体关系模型（Component/System/relation），裁剪为“服务节点 + 依赖边 + 版本快照”，不引入 Backstage/Istio/SkyWalking 等重型组件。

## Goals / Non-Goals

**Goals:**
- 拓扑成为控制面持久化的受管状态，脱离样本时间窗依赖；事故按生效时间读取对应版本。
- 用户可在控制台维护节点与依赖边，每次保存生成新版本并可回滚。
- 服务器部署更新能被发现并合并（新服务出现、下线服务标记 inactive），手动/锁定项不被覆盖。
- 事故拓扑与告警漏斗统一使用受管拓扑；样本 traces 不再阻塞拓扑展示。

**Non-Goals:**
- 不实现从 traces 自动生成依赖边建议（后续可选增强；`edge.source` 预留 `trace` 值）。
- 不从中间件容器自动推断边；默认过滤 mysql/redis/rabbitmq/prometheus。
- 不引入服务网格、注册中心、SSH 常驻服务或新的数据面组件。
- 不做拓扑节点坐标手工拖拽布局；沿用现有自动分层布局。

## Decisions

### 数据模型（版本快照）

- `topology_version(id, version_no, effective_from, source, note, created_at)`：`source ∈ seed | manual | deploy_sync | rollback`。
- `topology_node(id, version_id, service_name, display_name, kind, source, locked, active, first_seen_at, last_seen_at)`：`kind ∈ business | middleware | external`，`source ∈ seed | manual | discovered`；唯一键 `(version_id, service_name)`。
- `topology_edge(id, version_id, from_service, to_service, source, locked)`：`source ∈ seed | manual | trace`；唯一键 `(version_id, from_service, to_service)`。
- `topology_sync_state(id=1, last_attempt_at, last_success_at, last_status, last_message)`：记录最近一次部署同步结果。
- 版本不可变：保存/同步/回滚均复制并写入新版本；节点状态 `root/affected/suspect/healthy` 不落库，由事故报告与告警实时叠加。

### 初始种子

- 无版本时由 `TopologyBootstrap`（`@Profile("!test")`）调用 `ensureSeed()` 写入版本 1（source=seed），包含 6 个业务节点与 7 条已知依赖边：
  gateway→user/product/order，order→product/payment/notify，payment→product。
- 事故时间早于所有版本时取最早版本，避免历史事故（如 #9007）在首次初始化后无拓扑。

### 保存、回滚与校验

- `PUT /api/topology/current` 接收完整节点与边草稿；服务名必填且符合 `[A-Za-z0-9._-]{1,128}`，至少一个节点，节点名唯一，边端点必须存在于节点集合，禁止自环与重复边，`kind` 限定三类；非法输入抛 `IllegalArgumentException`（HTTP 400，code 40001）。
- 节点 `source/firstSeenAt/lastSeenAt` 由服务端按同名旧节点继承，旧节点不存在时新节点记 `source=manual`；边 `source` 同理，新边记 `manual`；`locked`/`active`/`displayName`/`kind` 接受用户输入。
- `POST /api/topology/versions/{id}/rollback` 复制目标版本节点与边写入新版本，`source=rollback`，`note=回滚到版本 v{n}`，`effectiveFrom=now`。

### 服务器部署同步

- 配置（`project.template.json`）：`topology.discovery.enabled=true`、`sshTarget=root@218.244.141.27`、`remoteCommand="docker ps --format '{{.Names}}'"`、`excludeNames=["mysql","redis","rabbitmq","prometheus"]`。
- `DeploymentDiscovery` 接口 + `SshDockerDeploymentDiscovery` 实现：用 `ProcessBuilder` 调本机 `ssh -o BatchMode=yes -o ConnectTimeout=6 <target> <remoteCommand>`，合并 stderr 读取输出，15 秒超时，非 0 退出或超时抛异常（消息不含密钥）。解析为去空去重行；同步服务按 `excludeNames` 大小写不敏感过滤。
- 合并规则（以最新版本为基线）：
  - 发现的新服务：新增节点，`source=discovered`、`active=true`、`locked=false`、`firstSeenAt=lastSeenAt=now`；
  - 已有发现/种子节点未出现在服务器上且 `locked=false`、`source!=manual`：标记 `active=false`；
  - `source=manual` 或 `locked=true` 的节点不因部署同步下线；
  - 原有边全部保留；同步不自动生成或删除边；
  - 结构（节点集合/active/source/kind/displayName/locked、边集合/source/locked）无变化时不生成新版本，只更新同步状态；有变化生成 `source=deploy_sync` 新版本，`effectiveFrom=now`。
- 同步触发：`TopologySyncScheduler`（`@Profile("!test")`，`@EnableScheduling` 同配置）每 60 秒轮询，组件内检查 `enabled`；手动 `POST /api/topology/sync`。失败写入 `topology_sync_state(last_status=failed, last_message=...)`，不影响其他接口；手动同步失败返回 HTTP 400 + 可读消息。
- `ProjectConfig` 新增 `topologyDiscoveryEnabled()/topologySshTarget()/topologyRemoteCommand()/topologyExcludeNames()`，模板新增 `topology` 段。

### 事故拓扑与漏斗

- `TopologyService.of` 不再调用 `SampleResolver/TraceTopologyService`：通过 `ManagedTopologyService.resolveForIncident(incident)` 取生效版本；无版本时返回 `available=false` 与原因「尚未配置服务拓扑，请在服务拓扑页维护或同步服务器部署」。只输出 `active=true` 的节点与两端均 active 的边；根因来自最新报告 `rootCauseService`，受影响为根因在受管边上的直接下游，告警服务为 suspect，其余 healthy。`TopologyView` 追加 `versionNo/versionSource/effectiveFrom`，节点追加 `displayName/kind/active`，边追加 `source`；`spanCount/selfDurationMs/callCount/totalDurationMs/avgDurationMs` 置 0，前端不再把它们当作有数据展示。
- `AlertFunnelService.downstreamServices` 改为从 `ManagedTopologyService` 读取事故生效版本的边，不再调用样本解析。

### 接口与前端

- `TopologyController`：
  - `GET /api/topology/current` → `{version, sync}`；`version` 含 `id/versionNo/effectiveFrom/source/note/createdAt/nodes/edges`，`sync` 含 `lastAttemptAt/lastSuccessAt/lastStatus/lastMessage`。
  - `PUT /api/topology/current` 请求体 `{nodes:[{serviceName,displayName,kind,locked,active}], edges:[{fromService,toService,locked}], note?}` → 新 current。
  - `GET /api/topology/versions` → 版本倒序列表（含节点/边）。
  - `POST /api/topology/sync` → `{changed, added, deactivated, reactivated, discovered, message}`。
  - `POST /api/topology/versions/{id}/rollback` → 新 current。
- 前端新增「服务拓扑」页（路由 `/topology`，侧栏位于事故列表/连接器之间或之后）：展示当前版本与同步状态；节点/边表格可增删改、锁定/启用开关、备注；保存、同步、历史版本与恢复按钮；加载/空/错误态与测试。
- `TopologyPanel` 展示受管版本信息（版本号/来源/生效时间），节点副标题在没有调用链统计时展示类型（业务/中间件/外部），边提示展示来源（种子/人工/遥测）；不可用提示指向服务拓扑页。

## Risks / Trade-offs

- 依赖边不会随 Docker 部署自动生成：新服务节点会出现但边需人工补齐或后续引入 trace 建议；这是为了不猜依赖、保证拓扑可信。
- 60 秒一次的 SSH 轮询依赖本机 OpenSSH 与免密配置；失败只记录同步状态并保留上一版本拓扑，不影响事故查看与诊断。服务器 IP 变更时需更新 `topology.discovery.sshTarget`。
- 版本快照以行为单位复制，当前实验床规模（十余节点/边）开销可忽略；后续节点很多时可再优化增量存储。
