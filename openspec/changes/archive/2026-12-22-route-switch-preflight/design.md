# Design

## Context

- 现有路由：`connector_route` 按组织持久化五个能力的适配器类型或 `auto`；`ConnectorService.query` 对显式路由只调用目标适配器，失败返回错误、不切换/不回退；`auto` 按真实源优先级依次尝试，仅能力没有真实适配器时才用 Mock。
- 现有前端：`ConnectorsPage.vue` 路由矩阵 `el-select` 变更后立即调用 `store.updateRoute` → `PUT /api/connectors/routes`；缺少切换前预检与试查对比。
- 已有约束：适配器无状态、按 `ConnectorContext` 访问目标；连接器配置含密钥字段须脱敏；路由修改需管理员角色。

## Goals / Non-Goals

**Goals:**
- 管理员切换路由前可预检目标源（连接器配置、适配器探活）并用同一示例请求对比当前源/目标源试查结果；
- 预检保持只读：不落库、不改连接器状态/配置、不影响当前路由；
- 预检不通过或接口失败时阻断确认；切换接口失败时保持原路由、不乐观更新；
- 既有路由接口与显式路由失败不回退语义保持兼容。

**Non-Goals:**
- 不实现自动回滚历史或自动切换回退（失败时保持原路由即可，回退仍由管理员显式选择）；
- 不改变诊断 Agent 工具名、入参与返回信封；
- 不新增数据源适配器或修改采集链路；
- 不实现跨组织批量切换。

## Decisions

### 1. 预检接口契约

`POST /api/connectors/routes/preflight`（`@RequireRole({"admin"})`），请求体：

```json
{
  "capability": "logs.search",
  "source": "loki",
  "service": "product-service",
  "metric": "process_cpu_usage",
  "keywords": ["error"],
  "limit": 3
}
```

- `capability` 必须在已知能力清单内；`source` 按现有路由规则规范化，显式源必须存在且支持该能力，否则抛参数校验错误（40001）。
- 示例字段均可选：`service` 缺省 `product-service`；`metrics.query` 的 `metric` 缺省 `process_cpu_usage`；`limit` 缺省 3，夹紧到 1..10；`keywords` 去空去重。预检请求不携带事故上下文，时间窗为空。
- 响应 `data` 包含：
  - `capability / currentSource / targetSource`；
  - `target`：解析后的适配器类型、名称、提供方、连接器状态（connected/disconnected/mock/missing）、是否 Mock、是否已配置；
  - `targetProbe`：`available / error / elapsedMs`；
  - `current` 与 `candidate` 对比行：`routeSource / source / mock / ok / error / itemCount / matchCount / truncated / durationMs`；
  - `sample`（service/metric/limit）、`switchable`、`blockingReason`。
- 不返回连接器配置值或密钥。

### 2. 预检执行与判定

- 复用 `ConnectorService` 按组织解析上下文的能力：新增只读 `previewQuery` 与 `preflightRoute`，把现有 `query` 的路由分发逻辑抽为内部方法，显式/auto 语义与现网查询一致。
- 对 `currentSource`（持久化路由）执行一次示例请求得到 `current`；对 `targetSource` 执行同一示例请求得到 `candidate`（`auto` 时按真实源优先级依次尝试，返回实际使用的 `source`）。
- 目标适配器解析：显式目标按 `targetSource` 直接查注册表；`auto` 目标先取 `candidate.source()` 再解析实际命中的适配器；随后读取同组织连接器行构造上下文并调用 `probe`；真实适配器缺少连接器行视为未配置，不调用探活。
- `switchable` 判定：目标已配置、探活可用、试查 `ok=true`（Mock 适配器按自身探活与 Mock 结果判定）。阻断原因优先为未配置 → 探活失败 → 试查失败。
- 预检只调用 `execute`/`probe`，不调用任何 `updateStatus/updateConfig/upsert` 路由或连接器写方法，确保只读。

### 3. 前端预检弹窗与失败保持

- 路由矩阵 `el-select` 的 `@change` 不再直接 PUT，而是打开“数据源切换预检”弹窗并调用 `POST /api/connectors/routes/preflight`（默认示例 service=product-service、limit=3）。
- 弹窗展示：能力与当前→目标路由、目标连接器名称/提供方/适配器/状态/Mock 标记、探测通过/耗时或失败原因、当前与目标试查对比表（数据源、结果、条目数、命中数、截断、耗时、错误）、阻断原因。
- “确认切换”仅在 `preflight.switchable === true` 且非加载中可用；点击后调用 `PUT /api/connectors/routes`。成功后才关闭弹窗、刷新路由并提示；切换失败时保持弹窗、展示失败原因且**不修改本地路由**。
- 预检失败/接口错误展示错误与“重试预检”，取消关闭后路由保持原值。
- 移除 `store.updateRoute` 中“响应形状异常时本地覆盖路由”的兜底：只有后端返回合法 `RoutesView` 才更新本地状态，否则抛错，避免失败或异常响应导致界面误显示切换成功。

## Risks / Trade-offs

- 预检会触发真实 SSH/HTTP 探测和一次小样本查询（limit ≤ 10），可能耗时数秒；弹窗使用 loading 与可重试错误态，不阻塞其他页面。
- 目标源探活或试查失败时默认阻断切换（即使管理员想强制切换）；如需切换需先修复连接器配置再重新预检，符合“失败不回退/不静默切换”的目标。
- 不同数据源返回结构/条数可能不同（如 Loki 仅索引部署后日志、ssh-log 读全文件），弹窗按原始计数展示并在 README 说明差异含义，不做语义合并。

## Acceptance Criteria

- [x] `openspec validate --all --strict` 通过；
- [x] 预检接口只读（路由/连接器状态与配置不变）、正确返回当前/目标试查对比与 `switchable/blockingReason`，非法能力/源返回参数错误、非管理员返回 403；
- [x] 前端管理员选择新路由先展示预检弹窗，预检通过确认后才 PUT；预检失败/接口失败/切换失败均保持原路由且不乐观更新，可重试/取消；
- [x] 后端单元/接口测试与前端页面测试覆盖预检通过、阻断、接口失败、切换失败保持、只读权限；
- [x] 全量门禁（Java/Python/前端/OpenSpec）通过，README 与 VERIFICATION 更新。
