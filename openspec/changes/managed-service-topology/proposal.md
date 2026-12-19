# Proposal

## Why

当前事故拓扑只能从与事故时间 ±2 分钟内匹配的 `traces.json` 取证样本重建：新事故（如 2026-12-19 手动触发的 #9007）没有对应实时样本时，事故详情直接显示「服务拓扑不可用」，告警漏斗的下游剥离也拿不到依赖边。拓扑本质上是服务器上微服务部署与调用关系的反映，会随着服务上下线、依赖调整而变化，不应该依附于某个恰好存在的时间窗样本。

## What Changes

- **受管拓扑状态**：新增拓扑版本、节点、依赖边与同步状态表；节点支持 `serviceName/displayName/kind/source/locked/active/firstSeenAt/lastSeenAt`，边支持 `fromService/toService/source/locked`，参考 Backstage Software Catalog 的实体与关系模型并裁剪为轻量版本快照。
- **版本与生效时间**：每次人工保存、部署同步有变化或回滚生成新版本（`versionNo/effectiveFrom/source/note`）；事故按 `startedAt` 取当时生效的最新版本，早于全部版本时取最早版本，历史拓扑不被后续改动重写。
- **初始拓扑**：首次启动在无拓扑版本时写入实验床 6 个业务服务与已知依赖边（source=seed），保证历史事故与新事故都能展示拓扑。
- **部署同步**：控制面通过只读 SSH 执行配置的 Docker 容器清单命令（如 `docker ps --format '{{.Names}}'`），过滤中间件后按规则合并：新服务自动加入为 discovered 节点、服务器上消失且非手动/未锁定的节点标记 inactive、手动或锁定节点保留、依赖边保留；支持定时轮询（60 秒）与手动「同步服务器部署」，同步失败记录状态但不影响控制台其他功能，服务器不新增常驻组件。
- **事故拓扑与漏斗切换**：`GET /api/incidents/{id}/topology` 与告警漏斗下游剥离改为读取受管拓扑版本；样本调用链不再作为拓扑可用性的先决条件。
- **拓扑管理接口与页面**：新增 `GET /api/topology/current`、`PUT /api/topology/current`、`GET /api/topology/versions`、`POST /api/topology/sync`、`POST /api/topology/versions/{id}/rollback`；前端新增「服务拓扑」页，支持节点/边增删改、保存新版本、同步服务器部署、查看历史与回滚；事故详情拓扑面板展示受管版本信息。

## Capabilities

### New Capabilities

- `service-topology`：受管服务拓扑的版本、节点/边维护、部署同步、查询与前端管理契约。

### Modified Capabilities

- `incident-forensics`：服务拓扑查询与告警漏斗的下游判定改为使用受管拓扑版本，样本调用链降级为可选增强。

## Impact

- 数据库：新增 `topology_version` / `topology_node` / `topology_edge` / `topology_sync_state` 四张表（`infra/db/init.sql` 与 H2 测试 schema 同步）。
- 后端：新增拓扑 model/mapper/service/controller/discovery/scheduler/bootstrap；改造 `TopologyService` 与 `AlertFunnelService`；`ProjectConfig` 增加部署发现配置读取。
- 前端：新增 `types/topology.ts`、`pages/TopologyPage.vue`、路由与导航；更新 `TopologyPanel.vue` 与 API 客户端。
- 部署配置：`config/project.template.json` 新增 `topology.discovery`（`enabled/sshTarget/remoteCommand/excludeNames`）。
- 验证：本机实测 SSH 只读 `docker ps` 可发现 6 个业务服务；自动化测试使用 H2 与假发现实现，不依赖真实服务器；不调用真实 LLM，费用 0 元。
