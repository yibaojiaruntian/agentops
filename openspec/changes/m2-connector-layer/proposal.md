# Proposal

## Why

M1 打通了「告警 → 事故 → 列表 → 详情」，但系统至今无法真正取证：事故详情页只有摘要占位，没有指标、没有日志、没有调用链，诊断结论无从谈起。M2 按《Aurora 复刻 详细开发规格》M2 里程碑引入连接器抽象与真实数据源接入，让「新增一个数据源不改主流程」这一架构承诺落地，并为 M3 的 Agent 工具调用提供可查询的真实数据。

本 change 同时解决一个长期隐患：数据源访问逻辑若直接散落在业务代码里，M3 的 Agent 将无法统一地按工具方式取证。连接器层把「指标查询、日志检索、服务状态、调用链、部署历史」收敛为统一的适配器契约。

## What Changes

- **连接器数据模型**：新增 `connector` 表（规格 6.4：名称、类别、提供方、状态、配置 JSON、时间戳），并提供内置连接器的初始化数据。
- **连接器注册表与适配器契约**：定义统一的连接器接口（能力标识、连通性探测、查询执行），新增按类型/提供方查找、按能力查找的注册表；新增一个数据源只需实现适配器并注册，不改动调用方。
- **Prometheus 指标适配器**：通过 Prometheus HTTP API 查询指标时序（`query` / `query_range`），返回带标签的时序点；连接器状态随实际探测结果更新。
- **日志文件检索适配器**：按服务、时间窗口与关键字检索本地日志文件，返回匹配行与命中计数；支持按行数上限截断。
- **骨架适配器**：服务状态、调用链、部署历史三个适配器按规格先提供骨架实现，未接真实源时返回 Mock 结构并显式标注 `mock`，不伪装为真实数据。
- **连接器接口**：`GET /api/connectors`（卡片列表）、`GET /api/connectors/{id}`（详情）、`PUT /api/connectors/{id}/config`（保存配置）、`POST /api/connectors/{id}/connect`（连接/断开探测）。
- **数据查询接口**：`POST /api/connectors/metrics/query`、`POST /api/connectors/logs/search`，供 M3 的 Agent 工具调用。
- **前端连接器页**：卡片栅格（原型 04），展示名称、类别、状态（Connected / Mock / Disconnected）、描述与操作按钮。

## Capabilities

### New Capabilities

- `connector-registry`: 连接器注册表与适配器契约——适配器的注册、查找、按能力检索、连通性探测与配置读写，以及「新增数据源不改主流程」这一可观察的架构行为。
- `datasource-query`: 数据源查询契约——指标时序查询与日志关键字检索的统一入参与返回结构、Mock 源的显式标注、时间窗口与截断规则。

### Modified Capabilities

（无。已发布的 `incident-lifecycle`、`alert-ingestion`、`project-foundation`、`service-health-chain` 的需求均不因本 change 改变。）

## Impact

- 新增 Java 代码：`connector/`（适配器契约、注册表、Prometheus 适配器、日志适配器、骨架适配器）、`model/Connector.java`、`mapper/ConnectorMapper.java` 与 XML、`web/ConnectorController.java`、`web/dto` 扩展。
- 修改 `apps/console`：`application.yml` 增加连接器与数据源配置段；`infra/db/init.sql` 增加 `connector` 表（幂等）与内置连接器初始化。
- 修改 `config/project.template.json`：增加 Prometheus 地址与日志根目录等连接器配置项（不含密钥）。
- 新增前端页面：`apps/frontend/src/pages/ConnectorsPage.vue` 重写为卡片栅格，`api/client.ts` 增加连接器与数据查询调用。
- 依赖：Prometheus 查询用 JDK 内置 `HttpClient`（不引入第三方客户端）；日志检索用本地文件 IO。
- 不改动实验床 `cascade-fault-lab/`、旧原型 `ops-console/`、`ops-monitoring/`；不引入 Redis/RabbitMQ；不向服务器新增任何常驻组件。
