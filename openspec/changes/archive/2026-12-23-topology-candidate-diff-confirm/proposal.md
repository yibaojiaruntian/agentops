# Proposal: 外部候选拓扑导入与差异确认（topology-candidate-diff-confirm）

## Why

受管服务拓扑已定位为**版本账本**，外部拓扑源只提候选、由人做差异确认——但目前没有任何入口能把外部候选送进账本：

- 现有 `TopologySyncService` 只从"服务器部署发现"刷新节点（且仅增减节点、不导入依赖边），没有"导入一份外部候选拓扑 → 看差异 → 确认后落成新版本"这条路径；
- 用户已明确不接受"手工在界面上画拓扑"作为主入口，需要的是"外部源给出候选、账本保存人确认过的结果"；
- 没有候选与差异的数据结构，也没有确认应用接口，前端服务拓扑页只有人工编辑与部署同步。

需要补上：候选导入、与当前版本的差异计算（新增/恢复/下线/属性变化/新增边/保留边）、确认应用（复用版本写入与保护规则）、候选状态管理，以及前端导入与差异确认界面。

## What Changes

- **候选存储**：新增 `topology_candidate` 表（`org_id`、`source`、`note`、`payload` JSON、`status`（`pending` / `applied` / `discarded`）、`created_at`、`applied_version_id`），提供幂等迁移脚本；候选按组织隔离。
- **候选导入接口**：`POST /api/topology/candidates`（admin/editor）提交一份候选（来源标识、备注、节点清单、依赖边清单），校验服务名合法且唯一、边端点存在、禁止自环与重复边；保存为 `pending` 并返回与当前版本的差异。`GET /api/topology/candidates?status=` 列表、`GET /api/topology/candidates/{id}` 详情（含差异）、`POST /api/topology/candidates/{id}/discard` 丢弃（admin/editor）。
- **差异计算**：以当前组织最新受管拓扑版本为基线，计算：
  - `addedNodes`（候选新增、当前不存在）、`reactivatedNodes`（当前存在但 active=false）、`deactivatedNodes`（当前 active 而候选未包含，且节点未被锁定、来源非 `manual`）、`blockedNodes`（建议下线但被锁定或来源 `manual`——保护规则，**不得自动下线**，需人工处理）、`changedNodes`（kind 变化）；
  - `addedEdges`（候选有、当前无）、`retainedEdges`（当前有、候选未包含——**默认保留**，不自动删除，与既有部署同步语义一致）。
- **确认应用**：`POST /api/topology/candidates/{id}/confirm`（admin/editor）按选择应用差异——请求包含按组接受开关与排除清单（节点名、`from->to` 边键）；应用时从当前版本复制节点与边，接受的新增节点以 `source=external` 写入、恢复节点置 active 并刷新 lastSeenAt、接受的下线节点置 active=false、接受的新增边以 `source=external` 追加，既有边保留；生成 `source=candidate` 的新版本并记录 note；候选状态置 `applied` 并记录 `applied_version_id`。无可应用变更时返回参数校验错误；已应用或已丢弃的候选不可再次确认。
- **前端**：服务拓扑页新增「导入外部候选」入口与弹窗：填写来源与备注并粘贴候选 JSON，提交后展示差异分组（新增服务 / 建议恢复 / 建议下线 / 受保护不可自动下线 / 属性变化 / 新增依赖边 / 保留的现有边），支持勾选要应用的项与按组开关，确认后刷新当前版本与历史版本；页面展示最近候选及其状态。保留既有手工编辑、部署同步、回滚功能。

## Capabilities

### Modified Capabilities
- `service-topology`：新增外部候选导入、差异计算与确认应用要求，补充 `source` 取值（`candidate`）与节点来源 `external`。

## Impact

- 代码：`infra/db`（新表 + 迁移）、`apps/console`（模型/Mapper/服务/控制器/测试）、`apps/frontend`（类型/API/拓扑页/测试）、`README.md`。
- 数据：已有库执行 `infra/db/migrate-topology-candidate.sql`（幂等建表）；不改既有拓扑版本表结构。
- 费用：0 元（不调用大模型）。
