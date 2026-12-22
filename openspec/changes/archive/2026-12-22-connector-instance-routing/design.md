# Design

## Context

- 现状见 `infra/db/init.sql`：`connector` 无 `adapter_type`/`environment`，唯一键 `(org_id, name)`；`connector_route` 为 `(org_id, capability) -> adapter_type`，`adapter_type` 为适配器类型或 `auto`。
- 既有 `ConnectorService` 通过 `BuiltinConnectors` 按连接器名称反查适配器类型，按内置名称查找唯一连接器行构造 `ConnectorContext`；`auto` 按真实适配器优先级依次尝试，仅无真实适配器时使用 Mock。显式路由失败不回退。
- Phase 3b 已提供只读预检 `POST /api/connectors/routes/preflight` 与前端预检弹窗；本变更在其上支持实例目标。

## Goals / Non-Goals

**Goals:**
- 同组织可拥有同一适配器类型的多个连接器实例，实例显式带 `adapter_type` 与 `environment`；
- 路由可绑定到具体实例（`instance:<id>`），也可继续用适配器类型（默认实例）或 `auto`；
- 查询、探活、预检均按实例上下文执行，跨组织不串用，失败不回退；
- 管理员可创建实例，连接器页与预检弹窗可展示并选择实例；既有接口兼容。

**Non-Goals:**
- 不删除/归档实例（后续变更再补生命周期）；
- 不实现能力契约强类型与 provenance（下一变更）；
- 不实现服务目录/标签映射（再下一变更）；
- 不新增真实适配器，不改 Loki/Fluent Bit 采集链路；
- 不改 Agent 工具名与返回信封。

## Decisions

### 1. 数据模型

- `connector` 增加：
  - `adapter_type VARCHAR(64) NOT NULL DEFAULT ''`：显式适配器类型；
  - `environment VARCHAR(32) NOT NULL DEFAULT 'default'`：环境标识（如 default/prod/staging），仅作实例区分与展示，不改变路由隔离边界（仍按组织隔离）。
- 唯一键保持 `(org_id, name)`：同一组织内实例名称唯一，可创建多个同 `adapter_type` 但不同名称/环境的实例。
- `connector_route` 增加 `connector_id BIGINT NULL`：
  - 非空表示绑定具体实例，`adapter_type` 列同时保存该实例的适配器类型（便于调试与兼容旧读取）；
  - 为空时沿用旧语义：`adapter_type` 为适配器类型（默认实例）或 `auto`。
- 迁移 `infra/db/migrate-connector-instance.sql` 幂等添加列，并按内置连接器名称回填 `adapter_type`；内置同步启动时也会写入显式 `adapter_type` 兜底。

### 2. 目标语法与默认实例

- 路由目标字符串：
  - `auto`：自动；
  - `instance:<connectorId>`：绑定实例；
  - 适配器类型（如 `loki`）：历史值，解析为该适配器类型的默认实例。
- 默认实例规则：同组织、同 `adapter_type` 下，优先名称等于内置定义名称的行（内置默认实例），否则取 id 最小实例。
- `GET /api/connectors/routes`：
  - `routes`：每能力当前目标（`auto` / 适配器类型 / `instance:<id>`）；
  - `available`：保留每能力可选适配器类型列表；
  - 新增 `instances`：每能力可用实例列表 `RouteInstanceView(connectorId, value, name, adapterType, environment, status, isDefault)`，其中默认实例的 `value` 为适配器类型，非默认实例为 `instance:<id>`（保留旧值选择）。
- `PUT /api/connectors/routes` 值校验：
  - `auto` 合法；
  - 适配器类型须已注册且支持该能力（保持旧行为）；
  - `instance:<id>` 须为当前组织连接器、其适配器已注册且支持该能力；否则 40001。
- 执行语义：
  - 显式实例路由：只加载该实例配置构造 `ConnectorContext` 并调用对应适配器；
  - 显式适配器路由：解析默认实例后执行（缺少真实内置实例行时返回原可读错误，不静默换实例）；
  - `auto`：按真实适配器优先级，各适配器使用各自默认实例尝试；全部失败返回真实错误；仅无真实适配器时使用 Mock。不遍历同一适配器的多个实例，避免一次 auto 查询重复打多个环境。
  - 实例被删除或不属于当前组织时返回可读失败，不换源。

### 3. 创建实例与前端

- `POST /api/connectors`（管理员）请求 `{name, adapterType, environment?, config?}`：校验名称非空且当前组织未重名、适配器存在、环境默认 `default`；配置缺省按适配器类型使用既有默认配置模板（内置适配器用 `ProjectConfig` 默认值），传入配置按 JSON 对象校验；初始状态：Mock 适配器为 `mock`，真实适配器为 `disconnected`。
- 连接器视图新增 `environment` 字段，`adapterType` 以显式列为准（旧行回退原有按名称反查）。
- 连接器页管理员可见「新增实例」按钮，弹窗填写名称、适配器类型（来自路由可选适配器类型）与环境；创建成功后刷新连接器与路由。
- 路由矩阵每个能力的选择器优先使用后端 `instances` 列表（标签展示实例名、环境、适配器类型），无 `instances` 时退回原有 `available` 选项；预检接口请求与确认切换的 `source` 直接使用目标值（`instance:<id>` / 适配器类型 / `auto`）。
- 预检响应 `target` 增加 `connectorId`、`environment`；前端预检弹窗展示目标实例名称、环境、适配器类型；原有阻断/重试/失败保持逻辑不变。
- 非管理员只读：实例创建入口隐藏，路由选择器禁用。

## Risks / Trade-offs

- 迁移需新增列并回填：旧库未执行迁移时新代码查询会因缺列失败，README 与启动日志提示执行 `migrate-connector-instance.sql`。
- 旧自定义适配器（非内置）没有连接器行时仍按既有约定返回空配置上下文执行（兼容既有测试与 Mock 适配器）；内置真实适配器仍要求当前组织存在默认实例行。
- `auto` 只使用各适配器默认实例，不轮询同适配器所有实例：牺牲“自动跨环境故障转移”，换取语义可预测；需要特定环境时显式绑定实例。
- 名称唯一键未改为 `(org_id, environment, name)`：同一组织允许同名不同环境暂不支持，可后续迁移放宽。

## Acceptance Criteria

- [ ] `openspec validate --all --strict` 通过；
- [ ] 迁移脚本幂等；内置同步后每个组织具备带显式 `adapter_type` 的默认实例；管理员可创建同适配器类型的第二个实例（不同名称/环境）；
- [ ] 路由可绑定 `instance:<id>` 并在重启后保持，跨组织不可见/不可绑定；非法实例/不支持能力返回 40001；
- [ ] 查询、预检与试查对比按绑定实例配置执行，失败不回退其他实例/组织/Mock；既有适配器类型/auto 路由与 `GET/PUT /api/connectors/routes` 兼容；
- [ ] 前端支持新增实例、路由矩阵选择实例、预检展示实例并确认切换，非管理员只读，既有预检与失败保持用例回归通过；
- [ ] Java/前端/Python/OpenSpec 全量门禁通过，实测与 `VERIFICATION.md`、README 更新。
