# Design: 外部候选拓扑导入与差异确认

## 背景

受管拓扑是**版本账本**，外部源只提候选、由人做差异确认。现有 `TopologySyncService` 只从服务器部署发现刷新节点（且只增减节点、不导入边），缺少"提交一份外部候选 → 看差异 → 确认后落成新版本"的路径。

## 决策

### 1. 候选独立存储、独立状态机

```sql
CREATE TABLE topology_candidate (
  id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id             BIGINT       NOT NULL DEFAULT 1,
  source             VARCHAR(64)  NOT NULL,
  note               VARCHAR(255),
  payload            TEXT         NOT NULL,
  status             VARCHAR(16)  NOT NULL DEFAULT 'pending',
  applied_version_id BIGINT       NULL,
  created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
```

- `payload` 存候选节点与边的 JSON（`{"nodes":[{serviceName,displayName,kind}],"edges":[{fromService,toService}]}`），不展开成子表：候选是**外来物的原始快照**，不需要参与版本快照的按版本查询，也没必要为它做级联。
- 状态机：`pending` → `applied`（确认生成新版本）或 `discarded`（丢弃）。终态不可再确认/丢弃。
- 候选按组织隔离；已应用/已丢弃的候选保留为历史，供审计。

### 2. 差异计算：与最新版本对比，保护规则原样复用

以当前最新受管拓扑版本为基线：

| 分组 | 定义 | 默认应用 |
| --- | --- | --- |
| `addedNodes` | 候选有、基线无 | 接受（可排除） |
| `reactivatedNodes` | 基线存在但 `active=false` | 接受（可排除） |
| `changedNodes` | 基线存在，`kind` 与候选不同 | 接受（可排除） |
| `deactivatedNodes` | 基线 active、候选未包含，且 `!locked && source != manual` | 接受（可排除） |
| `blockedNodes` | 基线 active、候选未包含，但 `locked` 或 `source = manual` | **不可应用**（保护规则：人工维护/锁定的节点不被自动下线），只展示原因 |
| `addedEdges` | 候选有、基线无 | 接受（可排除） |
| `retainedEdges` | 基线有、候选未包含 | **保留**（不自动删边，与部署同步语义一致），只展示 |

保护规则直接沿用 `TopologySyncService` 的 `!old.isLocked() && !SOURCE_MANUAL.equals(old.getSource())`；`blockedNodes` 不进入任何应用分支，界面展示为"受保护，需在拓扑页人工处理"。

### 3. 确认应用：按选择合并后写新版本

`POST /api/topology/candidates/{id}/confirm` 请求体：

```json
{
  "applyAddedNodes": true, "applyReactivatedNodes": true, "applyDeactivatedNodes": true,
  "applyChangedNodes": true, "applyAddedEdges": true,
  "excludeNodes": ["some-service"], "excludeEdges": ["a->b"],
  "note": "确认 K8s 候选"
}
```

- 以最新版本快照为底复制节点与边；按开关与排除清单逐项应用：
  - 新增节点：`source=external`、`active=true`、`firstSeenAt/lastSeenAt=now`；
  - 恢复节点：`active=true`、`lastSeenAt=now`（保留原 source）；
  - 下线节点：`active=false`（只处理 `deactivatedNodes`，`blockedNodes` 永远跳过）；
  - 属性变化：更新 `kind`；
  - 新增边：`source=external`。
- 生成 `source=candidate` 新版本，note 取用户填写或默认"确认外部候选：{source}"。
- 若一次应用后**没有任何结构变化**（所有组都未接受或为空），返回 40001「没有可应用的候选变更」，不生成版本、候选状态不变。
- 成功后候选置 `applied` 并记录 `applied_version_id`；响应返回候选视图 + 新版本视图，前端刷新。

### 4. 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/topology/candidates` | 导入候选（admin/editor），返回候选 + 差异 |
| GET | `/api/topology/candidates?status=` | 候选列表（默认全部，按创建时间倒序） |
| GET | `/api/topology/candidates/{id}` | 候选详情 + 差异（基于当前最新版本重算） |
| POST | `/api/topology/candidates/{id}/confirm` | 确认应用（admin/editor） |
| POST | `/api/topology/candidates/{id}/discard` | 丢弃（admin/editor） |

### 5. 前端

服务拓扑页顶部按钮区新增「导入外部候选」；弹窗里选择来源（文本输入，如 `kubernetes` / `otel` / `cmdb`）、备注、候选 JSON 文本框（带格式校验），提交后下方（或侧栏）展示候选详情与差异表：每个分组一行/一表，带勾选与按组开关，确认按钮提交选择；应用成功提示新版本号并刷新当前版本与历史版本。候选列表展示最近若干条及状态（待确认/已应用/已丢弃）。

候选 JSON 形状（与后端 `CandidateInput` 一致）：

```json
{
  "nodes": [
    {"serviceName": "gateway-service", "displayName": "网关", "kind": "business"}
  ],
  "edges": [
    {"fromService": "gateway-service", "toService": "product-service"}
  ]
}
```

## 风险

| 风险 | 处理 |
| --- | --- |
| 误下线人工维护节点 | `blockedNodes` 规则复用既有保护；`manual` 与 `locked` 节点永不进入应用分支 |
| 边被误删 | `retainedEdges` 只展示不删除，既有边原样复制进新版本 |
| 重复确认 | 终态候选（applied/discarded）再次确认/丢弃返回 40001 |
| 候选 JSON 非法 / 服务名非法 | 导入时全量校验并返回 40001，不写入候选 |
| 无变化却生成空版本 | 应用后无结构变化时返回 40001 且不生成版本 |

## 不做的事

- 不接真实外部拓扑源（K8s/OTel/Jaeger/CMDB）自动抓取——本轮提供候选导入接口与界面，外部源可后续用同一接口喂数据。
- 不改既有部署同步、手工编辑、回滚行为。
