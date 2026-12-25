# Design: 告警轻量关联与事故组（alert-incident-correlation）

## Context

- 告警经 Alertmanager webhook 进入 `AlertService`，同服务同时间窗告警已合并到一个事故；不同服务仍各自建事故。
- 受管拓扑由 `ManagedTopologyService` 提供版本化节点与有向依赖边（如 gateway → order → payment / product）。
- 诊断由 `DiagnosisRunService.submit` 创建 `diagnosis_task` 并派发 Python 引擎；每次诊断会产生模型调用费用。
- 诊断只读，不执行修复；告警恢复不应把事故置为已完成。

## Goals / Non-Goals

**Goals:**

- 在告警接入之上增加轻量、确定性、可解释的关联：时间簇 ±5 分钟 + 受管静态拓扑可达。
- 同一事故组只诊断根因事故，其余事故保留自身告警作为症状记录，可追溯根因。
- 关联失败不影响告警与事故入库。

**Non-Goals:**

- 不合并事故记录、不删除或迁移告警记录、不改变告警去重指纹规则。
- 不做基于指标相关性的动态因果推断或跨时间簇的长期关联。
- 不修改诊断报告输出契约与 Agent 执行链路。
- 不调整告警恢复语义（恢复不退诊断状态）。

## Decisions

### 1. 数据模型

`incident` 表新增：

- `incident_group VARCHAR(64) NULL`：组键；未成组为 null；
- `parent_incident_id BIGINT NULL`：根因为 null，症状事故为根因事故 id。

新增索引 `idx_incident_group`。更新 `schema-h2.sql` 与 `infra/db/init.sql`；新增 `infra/db/migrate-incident-correlation.sql`（基于 information_schema 判断的幂等 MySQL 8 迁移）。`Incident` 模型、Mapper XML 与视图同步两字段。

### 2. 关联算法

触发：`AlertService` 在创建新告警事故并落库后调用 `IncidentCorrelationService.linkNewIncident`；异常只记录 warn，不回滚告警入库。

并发控制：告警 webhook 并发推送不同服务时，按 `org:<orgId>` 对 `AlertService.ingest` 组织级串行（原锁键为 `orgId + "|" + service`）。原因：不同服务各自在事务快照中看不到对方刚建但未提交的事故，关联查询返回空，实测首轮级联注入产生的事故 9073–9076 全部未成组；按组织串行后键顺序创建与关联，级联事故 9077–9080 成功归入 `GRP-9077`，根因 9079。`AlertIngestLockTest` 用两服务并发 ingest 确定性验证串行。

步骤：

1. 读取组织受管拓扑的 active 边；失败或无拓扑则返回空边（不关联）。
2. 计算与目标服务静态可达的服务集合：正向可达 ∪ 反向可达（任意方向有路径即可），并排除自身。
3. 查询同组织、`source != manual`、事故开始时间在目标事故 `started_at ± 300 秒` 内的告警事故，再按「不同服务、在可达集合内、时间差 ≤ 300 秒」过滤，与当前事故组成成员集合。
4. 若成员并入已有事故组，通过 `selectByGroup` 将同组旧成员一并纳入 union，避免拆分已有组。
5. 组键取 union 中最小事故 id：`GRP-<minId>`。
6. 根因选择 `pickRoot`（按优先级）：
   - 组内下游可达数最少（拓扑最下游）的事故；
   - 非延迟类告警优先（标题含 latency / p95 / avg 视为延迟类）；
   - 更早的 `started_at`；
   - 更小的 id。
7. 回写 union 内所有事故的 `incident_group` 与 `parent_incident_id`（根因为 null，其余为根因 id），并同步内存对象。

### 3. 诊断守门

`DiagnosisRunService.submit` 在创建任务前检查事故 `parentIncidentId`：非空时抛出 `BusinessException(ErrorCode.BUSINESS_CONFLICT, "该事故是事故组 <group> 的症状事故，诊断只在根因事故 #<parent> 执行")`，不创建任务、不改变事故状态。

### 4. 视图与接口

- `Dto.IncidentView` 新增 `incidentGroup`、`parentIncidentId`（列表与详情均返回）。
- 新增 `GET /api/incidents/{id}/group`，返回 `IncidentGroupView(groupId, rootIncidentId, incidents)`：未成组时 `groupId=null`、仅含自身；成组时根因在前，其余按 `started_at`、id 排序。按当前组织隔离（跨组织按不存在处理）。
- 前端 `Incident` 类型补两字段；列表行展示「根因/症状」标记；详情头部展示事故组与根因/症状标签，症状事故隐藏诊断按钮并提供跳转根因事故按钮/提示。

### 5. 兼容性

- 未成组事故两字段为 null，既有行为不变。
- 手动事故（`source=manual`）不参与关联，也不把既有告警事故拉入其组。
- `AlertService` 保留旧构造兼容（无 correlation 时跳过关联）。
- 拓扑异常/为空时关联降级为不关联，事故保持独立。

## Risks / Trade-offs

- 拓扑缺失或错误会导致症状事故不被关联，诊断仍可单独执行（不会阻塞）。
- 根因启发式（最下游 + 非延迟优先）是确定性规则而非因果推断；若根因服务自身未触发告警而只有下游告警，仍以最下游告警事故为根因，需人工复核补充。
- 症状事故此前若已单独诊断完成，后续仍保持其历史报告；关联不删除已有报告。
- 前端隐藏按钮不是权限边界，后端提交守门是强约束。
