# 验证报告：外部候选拓扑导入与差异确认（topology-candidate-diff-confirm）

验证时间：2026-12-23。费用：0 元（不调用大模型）。

## 1. 数据库与模型

- `infra/db/init.sql` 与 H2 `schema-h2.sql` 增加 `topology_candidate`（`id/org_id/source/note/payload/status/applied_version_id/created_at`），`payload` 为候选节点与边的 JSON 原始快照，不展开子表。
- 新增幂等迁移 `infra/db/migrate-topology-candidate.sql`，本机 MySQL 8 实测执行成功（8 列就位，`status` 默认 `pending`）。
- 新增 `TopologyCandidate` 模型（含 `STATUS_PENDING/APPLIED/DISCARDED` 常量）与 `TopologyCandidateMapper`（接口 + XML）：insert（自增回填 id）、`selectByIdAndOrg`、`selectByOrg`（创建时间倒序）、`selectLatestPending`、`updateStatus`。
- `ManagedTopologyService` 新增 `SOURCE_CANDIDATE="candidate"` 与 `saveCandidateVersion(nodes, edges, note, effectiveFrom)`，复用既有 `writeVersion`（版本号递增、节点与边按版本快照写入）。

## 2. 候选导入与差异计算

- `TopologyCandidateService.importCandidate`：校验来源（`[A-Za-z0-9._-]{1,64}`，统一小写）、至少一个节点、服务名合法且唯一、边端点存在于候选节点、禁止自环与重复边、`kind` 仅 `business/middleware/external`；任一不合法抛 `IllegalArgumentException`（HTTP 400 + 40001），**不写入候选**。
- 导入前先取当前视图（无版本时懒初始化种子），保证「导入时展示的差异」与「确认时合并的基线」一致；确认流程也先取 `topologyService.current()` 快照，再用同一快照算差异与合并，避免两次读基线漂移。
- 差异分组（基线 = 当前组织最新受管拓扑版本）：`addedNodes`、`reactivatedNodes`（基线 `active=false`）、`changedNodes`（`kind` 变化，同时给出 `kind` 与 `baselineKind`）、`deactivatedNodes`（候选未包含且可下线）、`blockedNodes`（`locked=true` 或 `source=manual`，附原因「已锁定，不可自动下线」/「人工维护，不可自动下线」）、`addedEdges`、`retainedEdges`（基线有、候选未包含，只展示不删除）。
- 列表 / 详情 / 丢弃：`list(status)` 支持状态过滤且每条带基于当前版本的差异；`detail(id)` 差异按当前最新版本**重算**；`discard(id)` 仅 `pending` 可丢弃，终态抛 40001。

## 3. 确认应用

- `confirm(id, cmd)`：`ConfirmCommand` 的 5 个开关缺省即接受（`applyX()` 方法对 null 返回 true）；排除清单 `excludeNodes` / `excludeEdges`（`a->b`）在应用前归一化。
- 合并规则：新增节点写 `source=external`、`active=true`、`firstSeenAt/lastSeenAt=now`；恢复节点置 `active=true` 并刷新 `lastSeenAt`（保留原 source）；下线**只处理 `deactivatedNodes`**，`blockedNodes` 不进入任何分支；属性变化更新 `kind`；新增边写 `source=external`；既有边原样复制。
- 生成 `source=candidate` 新版本（note 取用户填写，缺省「确认外部候选：{source}」），候选置 `applied` 并记录 `applied_version_id`；**无结构变化抛 40001「没有可应用的候选变更」且不生成版本**，候选保持 `pending` 可调整后重试。
- 接口（`TopologyController` 注入 `TopologyCandidateService`，构造器改为 3 参）：`POST /api/topology/candidates`、`GET /api/topology/candidates?status=`、`GET /api/topology/candidates/{id}`、`POST .../confirm`、`POST .../discard`；写操作 `@RequireRole({"admin","editor"})`，跨组织按不存在处理（40401）。

## 4. 前端

- 类型：`types/topology.ts` 新增 `CandidateNodeInput/CandidateEdgeInput/CandidateImportPayload/CandidateNodeDiff/CandidateEdgeDiff/CandidateDiff/TopologyCandidateView/CandidateConfirmPayload/CandidateConfirmResult`，以及 `CANDIDATE_STATUS_LABELS`/`candidateStatusLabel`，并把 `candidate`（候选确认）、`external`（外部候选）补进版本/节点/边来源标签。
- API：`api.topology` 新增 `importCandidate / candidates(status?) / candidate(id) / confirmCandidate(id, payload) / discardCandidate(id)`。
- 服务拓扑页：顶部「导入外部候选」按钮与弹窗（来源、备注、候选 JSON 文本域；前端先校验来源非空、JSON 可解析、`nodes` 非空数组、`edges` 为数组）；提交后刷新候选列表并直接打开「候选差异确认」弹窗。弹窗按分组渲染（新增服务 / 建议恢复 / 属性变化 / 建议下线，带按组开关与逐项勾选；受保护不可自动下线与保留的现有边只读展示并给出原因），确认时把未勾选项转成 `excludeNodes`/`excludeEdges` 并带上 5 个开关与备注；成功后提示「已确认应用候选，生成新版本 vN」并刷新当前版本、历史版本与候选列表；确认失败保留弹窗并展示可读原因。页面底部「外部候选」表展示状态（待确认/已应用/已丢弃）、差异摘要、基线与备注，待确认候选可丢弃；已处理候选只读（确认按钮禁用、无丢弃入口），查看者角色导入与确认均禁用。

## 5. 测试

| 层 | 结果 |
| --- | --- |
| Java 全量 | **340 tests passed**（新增 `TopologyCandidateServiceTest` 10 个；`TopologyControllerTest` 新增 9 个候选端点用例、共 17 个；`AuthAndIsolationTest` 新增 1 个权限与跨组织用例、共 10 个） |
| 前端全量 | 20 文件 / **189 tests passed**（`topology.page.test.ts` 由 7 增至 15，`topology.api.test.ts` 由 4 增至 5；用 `--no-file-parallelism` 串行跑，避免既有 5s 抖动） |
| Python | ruff `All checks passed!`；pytest **102 passed**（本轮未改 Python 代码） |
| OpenSpec | `openspec validate --all --strict` → **19 passed, 0 failed** |

## 6. 端到端实测（本机控制台 8088 + MySQL 8，默认组织 1）

- 基线：`GET /api/topology/current` → `v4（deploy_sync）`、7 节点 7 边。
- 导入：`POST /api/topology/candidates`（`kubernetes`，含新增 `search-service`、缺 `notify-service`、`order-service` kind 改 `middleware`、新增边 `order-service->search-service`）→ 候选 `#1 pending`，`baselineVersionNo=4`，差异为「addedNodes=search-service；changedNodes=order-service:business->middleware；deactivatedNodes=notify-service,ops-log-collector；addedEdges=order-service->search-service；retainedEdges=order-service->notify-service」，`blockedNodes` 为空（该组织无锁定/人工节点）。
- 确认：`POST .../confirm`（`excludeNodes=["notify-service"]`）→ `status=applied`、`appliedVersionId=7`、新版本 `v5（candidate）`；新版本中 `search-service(external, active)`、`notify-service(seed, active)`、`order-service` 变 `middleware`、`order-service->search-service(external)`，其余节点与边保留。
- 无变化拒绝：与当前版本一致的候选 `#2` → 确认返回 `40001 没有可应用的候选变更`，版本数仍为 6，候选保持 `pending`。
- 终态：候选 `#1` 再次确认 → `40001 候选已处理（applied），不能再次确认`；再次丢弃 → `40001 候选已处理（applied），不能再丢弃`。
- 非法导入：边端点 `ghost-service` 不存在 → `40001 依赖边端点不存在: ghost-service`，不写入候选。
- 丢弃：候选 `#3`（`cmdb`）丢弃后 `status=discarded`；再确认 → `40001 候选已处理（discarded），不能再次确认`。
- 受保护规则：人工保存锁定 `gateway-service` 并新增 `custom-db`（`source=manual`）→ 导入只含 `order-service` 的候选，`blockedNodes=custom-db:人工维护，不可自动下线 | gateway-service:已锁定，不可自动下线`，`deactivatedNodes` 只剩其余非受保护节点；确认后 `gateway-service(active=true,locked=true)` 与 `custom-db(active=true,source=manual)` 保持活跃，其余按建议下线。
- 详情重算：已应用候选 `#1` 的 `detail` 中 `addedNodes=0`（`search-service` 已在基线中）。
- 清理：拓扑回滚后以 SQL 删除本轮产生的版本/节点/边/候选行并复位 `topology_sync_state`，库恢复为 `topology_version` 仅剩 `v1（seed）`、`topology_candidate` 为空、路由仍为默认 7 项。

## 7. 兼容性与遗留

- 既有手工保存、部署同步、回滚与历史版本行为**未改动**；`topology_version`/`topology_node`/`topology_edge` 表结构不变，仅新增一张候选表。
- `TopologyController` 构造器由 2 参改为 3 参（仅影响单测装配，Spring 注入无影响）。
- 不接真实外部拓扑源（K8s/OTel/Jaeger/CMDB）自动抓取：本轮提供候选导入接口与界面，外部源可用同一接口喂数据。
- 已知限制：`retainedEdges` 只展示不删除，若需删边仍需人工编辑拓扑；`blockedNodes` 只提示原因，处理需在拓扑页人工完成；候选 `payload` 不随版本变化更新（差异始终按当前最新版本重算）。
