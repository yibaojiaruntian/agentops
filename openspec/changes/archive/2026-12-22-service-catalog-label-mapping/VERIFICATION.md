# 验证报告：服务目录与标签映射（service-catalog-label-mapping）

验证时间：2026-12-22。费用：0 元（不调用大模型）。

## 1. 数据库与模型

- `infra/db/init.sql` 与 H2 `schema-h2.sql` 增加 `service_label_mapping`（`org_id + service_name + adapter_type + label_key` 四列唯一键，支持同一服务同适配器多标签）；新增幂等迁移 `infra/db/migrate-service-label-mapping.sql`，本机 MySQL 8 实测执行成功（表与 6 列就位）。
- 新增 `ServiceLabelMapping` 模型与 `ServiceLabelMappingMapper`（接口 + XML）：按服务+适配器查询、按组织查询、按 id+组织查询、四列 upsert、按 id+组织删除。

## 2. 服务目录（不新建服务表）

- `ServiceCatalogService.catalog(orgId)` 从 `ManagedTopologyService.latestViewOrNull` 的 **active 节点**派生条目，附各服务映射摘要与该目录来源的版本号/来源/生效时间；无版本时返回空目录 + `versionNo=null`，不伪造服务。
- 接口：`GET /api/service-catalog`、`GET /api/service-catalog/services/{name}/mappings`、`POST /api/service-catalog/mappings`（`@RequireRole({"admin","editor"})`）、`DELETE /api/service-catalog/mappings/{id}`（`@RequireRole({"admin"})`）。

## 3. 标签映射解析与生效

- `ConnectorContext` 新增不可变 `labels` 字段（5 参构造与 `fromJson` 保持兼容，新增带 labels 的重载与 `withLabels`）；`toString` 只输出标签键名、不输出值。
- `ServiceLabelResolver` + `ServiceLabelResolverImpl`：按 `orgId + adapterType + serviceName` 返回键值，无映射返回空；`ConnectorService` 在执行前解析并构进上下文快照（解析失败退回默认口径，不中断查询）。
- Prometheus：有映射拼 `metric{k="v",...}`（键名校验 + 值转义），无映射保持 `metric{service="X"}`；Loki：有映射按映射构造选择器，无映射沿用 `serviceLabel`。
- 溯源新增 `labelsApplied`（保留 11 参兼容构造）；预检摘要 `itemCount` 修正为**同时计入 `alerts` 与 `topology` 的节点/边**（实测发现并修复：原先 `service.topology` 预检显示 0 条）。

## 4. service.topology 转正

- 新增 `ManagedTopologyConnectorAdapter`（type `service-topology`、`mock=false`、`priority=50`）：返回 active 节点与两端 active 的边；`describeQuery` 返回 `受管拓扑版本 v{n}（{source}）`；无版本时返回可读错误。
- 移除 `service-catalog` 骨架 bean；上一轮"骨架注册"断言改为断言真实源已注册、骨架已移除。

## 5. 前端

- 新增「服务目录」页 `/service-catalog`（导航 + 路由）：目录来源版本、服务列表（服务名/显示名/kind/来源/锁定）、映射按适配器分组的表格；admin/editor 可新增或修改映射，admin 可删除（二次确认）；非 admin/editor 只读；空态、错误态、形状异常态与响应格式校验齐全；保留既有拓扑页不合并。

## 6. 测试

| 层 | 结果 |
| --- | --- |
| Java 全量 | 53 套件 / **320 tests passed**（新增 `ServiceCatalogLabelMappingTest` 9 个、`LabelSelectorMappingTest` 5 个，另更新 2 条既有断言） |
| 前端全量 | 20 文件 / **180 tests passed**（新增 `service-catalog.page.test.ts` 9 个、`service-catalog.api.test.ts` 5 个） |
| Python | ruff `All checks passed!`；pytest **102 passed**（本轮未改 Python 代码） |
| OpenSpec | `openspec validate --all --strict` → **19 passed, 0 failed** |

## 7. 端到端实测（本机控制台 8088 + MySQL 8，默认组织 1）

- 目录：`GET /api/service-catalog` → 版本 `v4（deploy_sync）`、**7 个服务**（6 个 seed + 1 个 `discovered` 的 `ops-log-collector`）。
- 映射保存：`order-service` + `prometheus` 的 `app=order` 与 `namespace=prod` 两条均保存成功（id 1、2）；非法值 `or"der` → HTTP 400 + 40001「标签值不能包含引号、换行或反斜杠」。
- 映射生效：查询 `order-service` 指标 → 下发 `process_cpu_usage{app="order",namespace="prod"}`、`provenance.labelsApplied={"namespace":"prod","app":"order"}`。
- **无映射回退**：查询 `product-service` 指标 → 仍下发 `process_cpu_usage{service="product-service"}`、`labelsApplied={}`（行为与变更前一致）。
- 隔离：以另一组织账号删除映射 id=1 → HTTP 404 + 40401「标签映射不存在: 1」。
- `service.topology`：`POST /api/agent/tools/get_topology` → `mock=false`、7 节点 7 边、`provenance.query=受管拓扑版本 v4（deploy_sync）`。
- 预检：`service.topology` → `switchable=true`、`candidate.mock=false`、`candItems=14`（7 节点 + 7 边）；`alerts.query` → `switchable=true`、`candidate.mock=true`、`candItems=1`。
- 清理：验证用映射行已删除，库恢复为 alice / bob / KuangYiWei 三个账号与默认组织 1 的既有拓扑。

## 8. 兼容性与遗留

- 无映射时 Prometheus/Loki 的查询行为与变更前**逐字一致**（有回归测试断言），既有 5 项能力与新增 2 项能力的返回形状不变。
- 映射变更不生成新拓扑版本；`connector`/`connector_route`/`topology_*` 表结构未改。
- 本变更**不接真实外部拓扑源**（K8s/OTel/Jaeger/CMDB），也不做外部候选导入与差异确认接口/界面（沿用既有部署同步路径，留待后续变更）；按用户确认的定位，受管拓扑保留为版本账本与差异确认界面。
- 已知限制：映射按 `service_name` 保存，节点被下线后映射仍在库中保留（节点可能恢复），目录只展示 active 节点的映射。
