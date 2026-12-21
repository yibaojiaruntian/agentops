# Design

## Context

- 连接器元数据来源：`BuiltinConnectors` 定义内置连接器清单，`ConnectorService.toView` 组装连接器卡片。
- 连接器配置保存在 `connector.config` JSON 中；密钥读取返回 `***`、保存时掩码保留原值。
- 路由接口 `GET/PUT /api/connectors/routes` 已按当前组织持久化到 `connector_route`。
- 前端 `ConnectorsPage.vue` 目前仅有 JSON 文本配置弹窗与查询预演，无路由切换 UI、无首次引导。

## Goals / Non-Goals

**Goals:**
- 配置弹窗对内置真实适配器展示结构化字段，按 schema 校验必填项，并保留掩码与未知字段；
- 新用户可从首次引导页看到连接器/拓扑就绪状态并跳转；连接器为空时给出明确引导；
- 前端可直接切换当前组织的各能力路由，无需脚本；
- 保持现有接口路径/信封兼容，现有测试与历史数据不破坏。

**Non-Goals:**
- 不新增 Loki/Nacos/Jaeger 等适配器；
- 不改拓扑种子写入逻辑（本变更只把非默认组织的 seed 拓扑在引导状态中视为未完成）；
- 不做连接器能力注册表重写、不做真实 LLM 调用。

## Decisions

### 1. 配置 schema 放在后端连接器视图

`ConnectorView` 增加 `List<ConfigField> configSchema`；`ConfigField` 字段：

```java
record ConfigField(String key, String label, String type, boolean required,
                   boolean secret, String placeholder, String help)
```

- `type` 取 `text` / `password`；密钥键使用 `ConnectorContext.isSecretKey` 判断，`secret=true` 且 `type=password`。
- 内置 schema：
  - `prometheus`：`baseUrl`（必填）、`apiToken`（可选，密钥）
  - `logfile`：`rootDir`（必填）
  - `ssh-log`：`sshTarget`（必填）、`remoteRoot`（可选，默认值占位提示）
  - `docker-state` / `docker-deploy`：`sshTarget`（必填）
  - 其他适配器（`log-trace`、Mock）返回空列表，前端退回 JSON 文本域。
- schema 只包含字段元数据，绝不包含配置值或密钥值。

### 2. 首次引导状态

新增 `GET /api/onboarding`（需登录，按当前组织）：

```json
{
  "completed": false,
  "connectors": { "ready": false, "total": 10, "connected": 0, "hint": "..." },
  "topology": { "ready": false, "versionNo": 1, "nodeCount": 6, "edgeCount": 7,
                "source": "seed", "hint": "..." }
}
```

- `connectors.ready`：当前组织中至少有一个非 Mock 连接器状态为 `connected`。
- `topology.ready`：存在最新拓扑版本且节点数 > 0，且（默认组织 1 或版本来源不是 `seed`）。新组织自动种子拓扑不会显示为已完成，提示用户编辑或部署同步。
- `completed = connectors.ready && topology.ready`。
- 服务无状态、只读，不写入数据库；直接复用 `ConnectorService.list(orgId)` 与 `ManagedTopologyService.listVersions()`（只读，不触发种子初始化）。

### 3. 前端结构

- 新增路由 `/onboarding` 与页面 `OnboardingPage.vue`，导航固定项「开始使用」；页面展示两步状态、提示与跳转按钮，完成时显示完成横幅，第三步给出「查看事故 / 接入告警」提示。
- `ConnectorsPage.vue`：
  - 空态使用 `el-empty`，保留「暂无连接器」文案并增加「查看接入引导」「刷新」按钮；
  - 配置弹窗：`configTarget.configSchema` 非空时渲染字段表单（标签、必填星号、占位、帮助文本，密钥字段 password 输入；掩码原样展示）；保存时以原配置 JSON 对象为底，仅覆盖 schema 字段并序列化回传，未知字段保留；无 schema 时保留原 JSON 文本域与合法性校验；
  - 新增「数据源路由切换」卡片：按能力展示标签、当前路由 select（选项 = auto + available）、admin 可切换，切换调用 `PUT /api/connectors/routes` 并提示结果；非 admin 禁用并提示；
  - 连接器刷新与路由读取并行；列表加载失败与路由加载失败分别提示。
- 前端状态：
  - `stores/connectors.ts` 新增 `routes`, `routesLoading`, `routesError`, `routeBusyCap`, `fetchRoutes()`, `updateRoute(cap, source)`；
  - `api/client.ts` 新增 `connectors.routes()`、`connectors.updateRoutes(map)`、`onboarding.status()`。
- 兼容：路由接口返回数组等异常形状时（测试或代理错误）前端静默不渲染卡片，不误报成功。

### 4. 安全与边界

- 配置表单提交仍走 `PUT /api/connectors/{id}/config`，掩码 `***` 由后端保留原值；前端不读取、不打印密码明文。
- 引导状态接口只返回计数与提示，不返回连接器配置值。
- 路由切换仍受 `admin` 角色限制，后端已有 `@RequireRole({"admin"})`。

## Risks / Trade-offs

- 新增 `ConnectorView.configSchema` 对大模型/测试无影响，只增加 JSON 字段；旧前端忽略该字段。
- 新组织种子拓扑在引导中仍显示为未完成，与拓扑页展示的实验床节点略有割裂；拓扑种子策略留待后续变更，本变更在提示中明确说明。
- 路由切换选择立即保存，无二次确认；通过按钮 loading 与失败回滚展示降低误操作。
- 空状态测试依赖现有 `el-empty` 文案「暂无连接器」保持不变。

## Acceptance Criteria

- [x] `GET /api/connectors` 返回的每个连接器带 `configSchema`，真实适配器字段与密钥标记正确，且不含配置值；
- [x] `GET /api/onboarding` 按当前组织返回两步状态与提示，计数正确；默认组织种子拓扑视为就绪、非默认组织 seed 拓扑视为未就绪；
- [x] 前端配置弹窗对 schema 连接器渲染字段并可保存，未知字段保留，无 schema 仍可 JSON 编辑；
- [x] 连接器空状态包含引导入口；首次引导页可加载、错误重试、展示完成/未完成状态并可跳转；
- [x] 连接器页可读取并切换当前组织路由，非 admin 禁用；切换成功后显示提示；
- [x] Java/Python/前端全量门禁与 `openspec validate --all --strict` 通过。
