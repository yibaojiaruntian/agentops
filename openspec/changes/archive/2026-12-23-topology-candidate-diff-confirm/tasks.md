# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `topology-candidate-diff-confirm` 变更（proposal/design/tasks/spec delta）并通过 `openspec validate --all --strict`

## 2. 数据库与模型

- [x] 2.1 `infra/db/init.sql` 与 H2 `schema-h2.sql` 增加 `topology_candidate` 表；新增幂等 `infra/db/migrate-topology-candidate.sql`
- [x] 2.2 新增 `TopologyCandidate` 模型、`TopologyCandidateMapper` 接口与 XML（插入、按组织列表、按 id+组织查询、更新状态与 applied_version_id）

## 3. 候选导入与差异计算

- [x] 3.1 `TopologyCandidateService`：导入校验（来源/备注/节点唯一与合法/边端点存在/禁自环与重复边），保存 `pending` 并返回差异
- [x] 3.2 差异计算：`addedNodes/reactivatedNodes/changedNodes/deactivatedNodes/blockedNodes/addedEdges/retainedEdges`，保护规则复用 `!locked && source != manual`
- [x] 3.3 候选列表/详情/丢弃；候选详情基于当前最新版本重算差异

## 4. 确认应用与接口

- [x] 4.1 `confirm`：按开关与排除清单应用差异（新增 `source=external`、恢复置 active、下线仅 `deactivatedNodes`、属性变化、新增边），生成 `source=candidate` 新版本，记录 `applied_version_id`
- [x] 4.2 无结构变化返回 40001 且不生成版本；终态候选再次确认/丢弃返回 40001
- [x] 4.3 `TopologyController` 新增 5 个候选接口（导入/列表/详情/确认/丢弃），权限 admin/editor；跨组织按不存在处理

## 5. 前端

- [x] 5.1 类型/API：候选视图、差异视图、导入/确认/丢弃接口
- [x] 5.2 服务拓扑页新增「导入外部候选」弹窗（来源/备注/JSON 校验）、差异分组展示与按组/排除选择、确认应用与丢弃、候选列表与状态

## 6. 测试与收尾

- [x] 6.1 Java 测试：导入校验、差异计算（含 blockedNodes 保护）、确认应用生成 candidate 版本、排除清单与开关、无变化 40001、终态重复操作 40001、权限与跨组织
- [x] 6.2 前端测试：导入弹窗校验、差异展示、确认应用刷新版本、丢弃、候选列表、权限只读
- [x] 6.3 全量门禁（Java/前端/Python/OpenSpec）+ 本机迁移与端到端实测（导入候选、看差异、确认生成 candidate 版本、blocked 保护、无变化拒绝）
- [x] 6.4 更新 README 与 VERIFICATION，归档并提交
