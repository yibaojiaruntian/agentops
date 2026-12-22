# Proposal

## Why

连接器页的路由切换目前在下拉框变更后立即提交 `PUT /api/connectors/routes`：切换前看不到目标数据源是否可达、能否返回数据，也无法对比当前源与目标源的试查结果；一旦目标源不可用或试查失败，用户只能事后再切回。随着 Loki、SSH 日志、日志文件等多真实源并存，需要一个“先预检、再对比、确认后切换”的安全流程，并保证任何失败都不改变原路由、不出现界面乐观更新。

## What Changes

- 后端新增管理员接口 `POST /api/connectors/routes/preflight`：在**不修改路由、连接器状态与配置**的前提下，解析目标路由适配器与连接器，执行目标适配器连通性探测，并用同一示例请求分别对当前路由与目标路由试查，返回可对比摘要与 `switchable / blockingReason`。
- 预检示例请求支持可选字段（`service` / `metric` / `keywords` / `limit`），缺省使用小样本默认值（service=`product-service`、metrics.query 的 metric=`process_cpu_usage`、limit=3 且上限受控），响应不回显连接器配置值或密钥。
- 前端连接器页路由矩阵：管理员选择新路由后先打开“数据源切换预检”弹窗，展示目标连接器/探测结果与当前/目标同请求试查对比；仅当目标已配置、探测通过且试查无错误时可点击“确认切换”，确认后才调用 `PUT /api/connectors/routes`。
- 预检接口失败、预检阻断或切换接口失败时：原路由保持不变，界面不做乐观更新，展示可读原因并支持重试/取消；切换成功后才更新界面并提示。
- 补充后端预检测试与前端页面测试，更新 README 与 OpenSpec 规格。

## Capabilities

- Modified: `connector-registry`（路由切换预检、试查对比与失败保持）

## Impact

- 后端：`ConnectorService`、`ConnectorRoutingService`、`ConnectorController` 及对应测试。
- 前端：`types/connector.ts`、`api/client.ts`、`stores/connectors.ts`、`pages/ConnectorsPage.vue`、`tests/connectors.page.test.ts`。
- 规格/文档：`openspec/specs/connector-registry/spec.md`、README、本变更 VERIFICATION。
- 兼容性：既有 `PUT /api/connectors/routes` 契约、`GET /api/connectors/routes` 与显式路由失败不回退语义不变。
- 费用：**0 元**（不调用大模型）。
