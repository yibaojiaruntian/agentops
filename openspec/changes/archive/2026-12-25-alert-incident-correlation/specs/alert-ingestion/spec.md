# alert-ingestion Specification (delta)

## ADDED Requirements

### Requirement: 告警事故轻量关联与事故组

系统 SHALL 在新的告警事故（非手动录入）创建后执行轻量关联：查找同一组织内、事故开始时间与当前事故相差不超过 300 秒、服务名不同、且与当前事故服务在受管静态拓扑上存在任一方向可达路径（正向或反向）的既有告警事故，组成或加入事故组。事故组 MUST 以组内最小事故标识生成组键 `GRP-<minIncidentId>`；若成员已属于其他事故组，系统 MUST 将该组既有成员一并纳入，不得拆分已有事故组。系统 MUST 为组选出唯一根因事故并回写全组成员的 `incident_group` 与 `parent_incident_id`：根因事故的 `parent_incident_id` 为 null，其余成员指向根因事故标识。根因选择 MUST 按确定性顺序：① 在组内拓扑上最下游（组内其他成员无该服务出发可达的）优先；② 非延迟类告警（标题不含 latency/p95/avg）优先；③ 更早开始的事故优先；④ 更小的事故标识优先。关联 MUST NOT 合并事故记录、MUST NOT 删除或迁移告警记录；手动事故与同服务事故 MUST NOT 参与关联；拓扑缺失或解析失败时 MUST 保持事故独立而不报错，且关联异常 MUST NOT 影响告警与事故入库。

#### Scenario: 上游症状事故挂到下游根因事故
- **WHEN** 已有 product-service 的资源类告警事故开始于 10:00:00，随后 gateway-service 的延迟类告警事故开始于 10:00:30，且拓扑存在 gateway → order → product 路径
- **THEN** 两条事故属于同一事故组 `GRP-<product 事故 id>`，product-service 事故为根因（`parent_incident_id=null`），gateway-service 事故 `parent_incident_id=product 事故 id`

#### Scenario: 新下游事故成为根因并重挂旧成员
- **WHEN** order-service 与 gateway-service 已在同组且 order 为根因，随后 product-service 在同一时间簇内新建事故且拓扑可达
- **THEN** 事故组重组，product-service 事故成为根因，原 order/gateway 事故的 `parent_incident_id` 更新为 product 事故 id

#### Scenario: 超出时间簇不关联
- **WHEN** 两服务在拓扑上可达，但事故开始时间相差 6 分钟（超过 300 秒）
- **THEN** 两条事故均不成组，`incident_group` 与 `parent_incident_id` 为 null

#### Scenario: 无有向路径不关联
- **WHEN** 两服务在同一时间簇内但拓扑上不存在任一方向的可达路径（例如 user-service 与 notify-service）
- **THEN** 两条事故不成组

#### Scenario: 手动事故与同服务事故不参与关联
- **WHEN** 当前事故来源为 manual，或时间簇内另一事故服务名与当前服务相同
- **THEN** 不建立事故组关系

#### Scenario: 资源类告警优先于延迟类告警
- **WHEN** 同一组内包含一个延迟类告警事故（标题含 p95）与一个资源类告警事故（标题不含 latency/p95/avg），且两者拓扑位置相同
- **THEN** 选择资源类告警事故为根因
