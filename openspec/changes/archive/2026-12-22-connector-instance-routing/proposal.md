# Proposal: 连接器实例模型与路由到实例

## Why

当前连接器与路由模型只能“每个内置连接器一行、路由只存适配器类型”：

- `connector` 表唯一键为 `(org_id, name)`，且没有显式 `adapter_type` / `environment` 列，适配器类型靠内置清单按名称反查，同一组织无法同时维护同一适配器的多个实例（如 Loki 生产与预发）。
- `connector_route` 只存 `adapter_type` 字符串或 `auto`，路由不能绑定到具体连接器实例；多实例后 `auto` 与显式路由都需要确定实例解析规则。
- 预检与连接器页只展示适配器类型，无法对目标实例做探活与试查对比，也无法在界面创建第二个实例。

这会导致后续接 K8s、GitHub/GitLab 等真实源时只能“一协议一实例”，多环境/多集群场景只能反复改配置，且能力契约与 provenance 缺少稳定的实例标识载体。需要先把连接器实例模型与实例路由定清楚，同时保持既有路由接口与显式失败不回退语义兼容。

## What Changes

- 数据库：`connector` 增加显式 `adapter_type`（适配器类型）与 `environment`（默认 `default`）列；`connector_route` 增加可空 `connector_id` 指向绑定实例；提供幂等迁移脚本并回填内置连接器的 `adapter_type`。
- 后端：
  - `Connector` / Mapper 与内置同步写入显式 `adapter_type` / `environment`；内置同步仍只创建默认实例，已有行不覆盖用户配置与状态。
  - 路由目标在 `auto` 与适配器类型之外支持 `instance:<connectorId>`：`PUT /api/connectors/routes` 校验实例属于当前组织、适配器存在且支持该能力；`GET /api/connectors/routes` 保留 `routes` / `available`，新增 `instances`（每能力可用实例列表及默认值）。
  - 查询与预检执行按路由解析具体实例上下文（`instance:<id>` 用绑定实例；适配器类型解析默认内置实例；`auto` 按真实适配器优先级使用各自默认实例），失败返回可读错误，不回退其他实例/组织或 Mock。
  - 新增管理员接口 `POST /api/connectors` 创建连接器实例（名称、适配器类型、环境，默认配置自动补齐）；连接器视图补充 `environment` 与显式 `adapterType`。
- 前端：连接器页支持管理员「新增实例」弹窗；路由矩阵展示实例选项（实例名 + 环境 + 适配器类型），预检弹窗展示目标实例信息，确认切换继续走预检后 PUT；非管理员只读。
- 兼容：既有 `GET/PUT /api/connectors/routes` 请求形状与值（适配器类型/自动）保持可用；连接器类型仍按适配器契约注册。

## Capabilities

### Modified Capabilities
- `connector-registry`：新增连接器实例模型与创建接口要求，更新路由与运行时切换要求以支持实例级路由与默认实例解析，补充实例预检与前端实例路由界面场景。

## Impact

- 代码：`infra/db`、`apps/console` 连接器模型/Mapper/服务/路由/控制器与测试、`apps/frontend` 连接器类型/API/store/页面与测试、`README.md`。
- 数据：已有库需执行 `infra/db/migrate-connector-instance.sql`（幂等）；既有 `connector` 与 `connector_route` 行保持兼容。
- 费用：0 元（不调用大模型）。
