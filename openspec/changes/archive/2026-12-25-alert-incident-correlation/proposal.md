# Proposal: 告警轻量关联与事故组（alert-incident-correlation）

## Why

级联故障发生时，同一时间窗内上游与下游多个服务会各自触发告警并各自创建事故。现状下每条事故都可单独提交诊断，造成两个问题：

- 同一根因被重复诊断，浪费模型调用预算与取证时间；
- 单事故视角只看到本服务的症状告警，容易把上游症状服务当作根因。

Agent Py 在时间窗内做过告警归一化来防止告警风暴；本变更在 AgentOps 告警接入层之上增加一层轻量关联：不合并事故、不丢弃告警，只把同一时间簇内静态拓扑可达的症状事故挂到事故组与根因事故下，并限制诊断只在根因事故执行。

## What Changes

- **事故组字段**：`incident` 表新增 `incident_group`（组键 `GRP-<组内最小事故 id>`）与 `parent_incident_id`（根因事故为空，症状事故指向根因事故 id），并新增索引；提供 H2/MySQL 初始化与幂等迁移脚本。
- **轻量关联服务** `IncidentCorrelationService`：新告警事故入库后，查找同组织、事故开始时间在 ±5 分钟内、不同服务、且与目标服务在受管静态拓扑上存在任一方向可达路径的告警事故，组成/加入事故组；包含既有同组成员；按「最下游 → 非延迟告警优先 → 更早开始 → 更小 id」选出根因事故并回写全组关系。手动事故、同服务事故不参与关联；拓扑不可用时保持独立。
- **诊断守门**：症状事故（`parentIncidentId` 非空）提交诊断时返回业务冲突错误并提示根因事故，不创建诊断任务；根因事故可正常诊断。
- **接口与视图**：事故视图新增 `incidentGroup` 与 `parentIncidentId`；新增 `GET /api/incidents/{id}/group` 返回 `{groupId, rootIncidentId, incidents}`，根因事故排在首位。
- **前端展示**：事故列表区分根因/症状；详情头部展示事故组与根因/症状标签，症状事故提供跳转根因事故的入口且不显示「开始诊断」按钮。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `alert-ingestion`：新增告警事故的轻量关联、事故组/父事故回写规则。
- `incident-lifecycle`：事故字段新增事故组与父事故关系；新增事故组查询视图。
- `diagnosis-orchestration`：症状事故禁止提交诊断，返回业务冲突并指引根因事故。
- `console-ui`：事故列表与详情展示根因/症状及事故组，并引导症状事故到根因诊断。
