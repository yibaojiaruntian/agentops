# 验证报告：连接器实例模型与路由到实例（connector-instance-routing）

验证时间：2026-12-22。费用：0 元（不调用大模型）。

## 1. 数据与模型

- `infra/db/init.sql`：`connector` 增加 `adapter_type VARCHAR(64) NOT NULL DEFAULT ''`、`environment VARCHAR(32) NOT NULL DEFAULT 'default'`；`connector_route` 增加可空 `connector_id BIGINT`；唯一键仍为 `(org_id, name)`。
- `infra/db/migrate-connector-instance.sql`（幂等）：动态 SQL 按 `information_schema` 判断后加列，再按 11 个内置名称回填 `adapter_type`。
- `apps/console/src/test/resources/schema-h2.sql` 同步加列。
- 本机 MySQL 8 实测执行迁移：`connector` 与 `connector_route` 三列就位，21 行内置连接器 `adapter_type` 全部回填（`prometheus/loki/logfile/ssh-log/log-trace/docker-state/docker-deploy/pagerduty/orchestrator/github/feishu`），`environment` 均为 `default`。
- `ConnectorMapper` 新增 `selectByAdapterType(orgId, adapterType)`（按 id 升序）；`ConnectorMapper.xml` 列/resultMap/insert/upsert 支持新列（upsert 不清空已有 `environment`）；`ConnectorRouteMapper.xml` 读写 `connector_id`。

## 2. 后端行为

- **默认实例解析**：`findByAdapterType` 先按显式 `adapter_type`（id 最小），旧数据回退按内置名称；与 `ConnectorRoutingService.view` 的默认实例（id 升序第一条）一致。
- **路由目标**：`auto` / 适配器类型 / `instance:<id>`；`validateTarget(orgId, capability, source)` 校验实例属于当前组织、适配器已注册且支持该能力；`connector_route` 同时写 `adapter_type` 与 `connector_id`；`route()` 返回绑定值 `instance:<id>`。实例前缀非数字（如 `instance:abc`）与不存在/跨组织实例统一报「连接器实例不存在」。
- **执行语义**：`executeRoute` 解析 `instance:<id>` 后按该实例配置快照执行；实例不存在、适配器不支持或执行失败返回可读失败且不换源；`auto` 仍按真实适配器优先级使用各自默认实例，缺失连接器不静默回退。
- **视图**：`ConnectorView` 新增 `environment`；`adapterType` 显式列优先；`RoutesView` 新增 `instances`（默认实例 value=适配器类型、非默认=`instance:<id>`），`routes`/`available` 保持不变。
- **创建实例接口**：`POST /api/connectors`（管理员），名称非空 ≤128 且组织内唯一、适配器已注册、环境缺省 `default` ≤32、配置缺省用内置模板否则校验 JSON 对象；校验失败 40001 不写库。
- **文案**：连接器错误提示统一由「当前工作空间」改为「当前组织」（含 `DockerServiceStateConnectorAdapter`）。

## 3. 测试

| 层 | 结果 |
| --- | --- |
| Java 全量 | 50 套件 / **294 tests passed**（新增 `ConnectorInstanceRoutingTest` 11 个） |
| 前端全量 | 18 文件 / **163 tests passed**（连接器页 27、连接器 API 13） |
| Python | ruff `All checks passed!`；pytest **93 passed** |
| OpenSpec | `openspec validate --all --strict` → **19 passed, 0 failed** |

新增覆盖：内置同步写入显式 `adapter_type`/`environment` 且不覆盖已有环境；同适配器第二实例创建与校验（空名/重名/未注册适配器/非法 JSON/非对象/超长环境）；路由绑定实例并按实例配置查询（错误只指向实例端口）；跨组织与不存在实例被拒且路由不变；`RoutesView.instances` 默认标记与值；实例目标预检返回 connectorId/environment/name；重启后实例路由保持；适配器类型路由解析默认实例；实例视图脱敏；控制器创建实例信封与 40001；鉴权（非管理员 40301、未登录 40101、跨组织实例 40001）；前端新增实例弹窗（提交字段、成功后刷新、失败展示原因不关窗、非管理员无入口）与路由选择器实例选项。

## 4. 端到端实测（本机控制台 8088 + MySQL 8，临时账号已清理）

- 迁移后重启控制台（含新代码），`/api/health` 200。
- 创建第二实例「Loki 预发」（`loki` / `staging` / `{"baseUrl":"http://127.0.0.1:19999"}`）→ 返回视图含 `adapterType=loki`、`environment=staging`，与内置「Loki 日志」并存。
- `GET /api/connectors/routes` 的 `instances.logs.search` 同时列出 `loki`（默认，value=`loki`）与 `instance:<新 id>`（staging，isDefault=false）。
- 绑定 `logs.search` 到该实例：`PUT` 返回 200 且路由值为 `instance:<id>`；`POST /api/connectors/logs/search` 错误只指向实例配置（`无法连接 http://127.0.0.1:19999`），未回退到同适配器的另一实例。
- 该实例预检：`switchable=false`、`target.connectorId=<id>`、`target.environment=staging`、`blockingReason=目标连接器探测失败: Loki 不可达: 无法连接 http://127.0.0.1:19999（Loki 未启动或隧道未建立）`；预检前后路由不变。
- 隔离与非法输入：以另一组织账号绑定该实例 → 400 + 40001「连接器实例不存在: instance:<id>」；`instance:abc` → 400 + 40001。
- 默认实例回归：`loki` 预检 `switchable=true`（当前/目标试查均 3 条）→ 切换后查询 `source=loki`、`mock=false`、`matchCount=201`；`ssh-log` 预检同样 `switchable=true`。
- 清理：临时测试账号、组织、连接器与路由行全部删除，库恢复为 alice / bob / KuangYiWei 三个账号与默认组织 1 的 5 条路由。

## 5. 兼容性与遗留

- 既有 `GET/PUT /api/connectors/routes` 请求形状与值（适配器类型、`auto`）保持可用；`routes`/`available` 字段未变；旧响应无 `instances` 时前端按空数组处理并回退连接器列表名展示。
- 显式路由失败不回退、不静默换源/回退 Mock 的语义未变。
- 本变更不含实例删除/编辑生命周期、不改能力契约与 provenance、不新增真实适配器（按用户确认顺序留待后续变更）。
- `connector` 唯一键仍为 `(org_id, name)`，实例名称必须在组织内唯一。
