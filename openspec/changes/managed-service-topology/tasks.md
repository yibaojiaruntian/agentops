# Tasks

## 1. 数据库与配置

- [x] 1.1 `infra/db/init.sql` 与测试 `schema-h2.sql` 新增 `topology_version` / `topology_node` / `topology_edge` / `topology_sync_state`
- [x] 1.2 `ProjectConfig` 增加 topology.discovery 配置读取；`project.template.json` 新增 `topology` 段

## 2. 后端受管拓扑

- [x] 2.1 新增拓扑 model/mapper/XML（version/node/edge/sync_state）
- [x] 2.2 新增 `ManagedTopologyService`：初始种子、当前视图、人工保存（校验/继承旧元数据）、按事故时间取版本、回滚
- [x] 2.3 新增 `DeploymentDiscovery` / `SshDockerDeploymentDiscovery` 与 `TopologySyncService`：解析容器清单、过滤、合并、同步状态、失败留痕
- [x] 2.4 定时轮询 `TopologySyncScheduler`（非 test profile）与启动种子 `TopologyBootstrap`
- [x] 2.5 `TopologyService` 与 `AlertFunnelService` 切换到受管拓扑；`TopologyView` 填充版本/节点/边扩展字段
- [x] 2.6 `TopologyController`：current / save / versions / sync / rollback 接口

## 3. 前端拓扑管理

- [x] 3.1 新增 `types/topology.ts`；`api/client.ts` 增加 topology 接口封装
- [x] 3.2 新增 `pages/TopologyPage.vue`：当前版本/同步状态、节点与边编辑、保存、同步、历史与恢复
- [x] 3.3 路由 `/topology`、导航入口；更新 `TopologyPanel.vue` 支持受管拓扑展示与版本信息

## 4. 测试与验证

- [x] 4.1 Java：ManagedTopologyService/部署同步/控制器/TopologyService 与既有测试回归
- [x] 4.2 前端：TopologyPage、API、TopologyPanel 测试与 typecheck/test/build
- [x] 4.3 OpenSpec 校验；应用 init.sql 到本地 MySQL；重启控制台验证初始种子、事故 9007 拓扑、真实 SSH 同步
- [x] 4.4 更新 README 与 VERIFICATION.md，归档 change 并提交
