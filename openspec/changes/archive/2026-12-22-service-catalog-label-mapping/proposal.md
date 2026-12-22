# Proposal: 服务目录与标签映射（service-catalog-label-mapping）

## Why

上一变更把能力契约与溯源定清楚后，暴露出一个更靠前的问题：**同一个服务在不同数据源里叫不同的名字**。

- Prometheus 里是 `service="order-service"`，Loki 里是服务标签（可配置 `serviceLabel`，默认 `service`），K8s 里是 `namespace=prod, app=order`，Git 仓库里是 `order-service`，部署平台里可能是另一个名字。当前适配器把**规范服务名直接当标签值**下发（`PrometheusConnectorAdapter.buildPromQl` 拼 `metric{service="X"}`，Loki 用全局 `serviceLabel`），只支持"全局一个口径"，无法按服务区分。结果就是：Agent 查到的可能是**错服务的数据**，而且溯源里看不出"规范服务名 → 实际标签值"的换算。
- 同时，受管拓扑的节点表其实已经是服务身份载体（`serviceName / displayName / kind / source / locked / active / firstSeenAt / lastSeenAt`），却只被当作"画图数据"，没有作为**可查询的服务目录**暴露出来。
- `service.topology` 能力目前是骨架占位（`mock=true` 空拓扑），而受管拓扑版本账本本身就是可查询资源——"外部源提候选、人做差异确认"的定位（用户已确认）需要这个能力真正读账本，而不是返回空。

## What Changes

- **服务目录（读受管拓扑节点）**：新增只读接口 `GET /api/service-catalog`，从当前组织受管拓扑的 **active 节点**派生服务目录条目（规范服务名、显示名、kind、来源、是否锁定、首次/最近发现时间），并附该服务已有的标签映射摘要。**不新增服务表**——服务身份以受管拓扑节点为准，避免第二份真相源。
- **标签映射表**：新增 `service_label_mapping`（`org_id + service_name + adapter_type + label_key → label_value`，唯一键四列组合），配套幂等迁移脚本；提供 `GET /api/service-catalog/mappings`、`PUT /api/service-catalog/mappings`（admin/editor 保存 upsert）、`DELETE /api/service-catalog/mappings/{id}`（admin 删除）。
- **映射在查询期生效**：新增 `ServiceLabelResolver`（按 `orgId + adapterType + serviceName` 返回标签键值；无映射时回退默认口径 `service=<规范服务名>`）。Prometheus 与 Loki 适配器在下发查询前解析映射，把规范服务名换算为各源实际的标签选择器；**映射解析结果 MUST 写进 provenance 的 `query` 与新增的 `labelsApplied` 字段**，使证据能显示换算过程。
- **`service.topology` 转正**：新增真实适配器读取受管拓扑版本（active 节点 + 两端 active 的边），返回 `mock=false`，溯源携带版本号、来源与生效时间；移除 `service.topology` 的骨架注册（`alerts.query` 骨架保留）。真实源优先级低于骨架，`auto` 自动命中真实源。
- **前端**：新增「服务目录」页，展示服务列表（规范名/显示名/kind/来源/锁定/活跃）与该服务的标签映射（按适配器分组），管理员/编辑者可新增或修改映射、管理员可删除；保留既有服务拓扑页作为**版本账本与差异确认**界面，不合并。

## Capabilities

### Modified Capabilities
- `service-topology`：受管拓扑节点同时作为服务目录来源；新增服务目录与标签映射要求；`service.topology` 能力由骨架升级为读账本的真实源。
- `connector-registry`：新增标签映射解析与在查询期应用的要求，映射结果进入溯源。
- `datasource-query`：`service.topology` 从占位改为真实数据；溯源新增 `labelsApplied`。

## Impact

- 代码：`infra/db`（新表 + 迁移）、`apps/console`（新模型/Mapper/服务/控制器、Prometheus 与 Loki 适配器、新增拓扑真实适配器、溯源字段）、`apps/frontend`（新服务目录页 + 路由/导航 + 测试）、`README.md`。
- 数据：已有库执行 `infra/db/migrate-service-label-mapping.sql`（幂等建表）；无既有数据迁移。
- 费用：0 元（不调用大模型）。
