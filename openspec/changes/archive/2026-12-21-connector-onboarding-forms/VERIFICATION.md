# Verification: connector-onboarding-forms

日期：2026-12-21  
范围：连接器配置 schema 表单、首次引导状态与引导页、连接器空状态引导、多源路由切换界面。  
费用：**0 元**（未调用真实大模型；全部为本地单元/集成测试、前端组件测试与构建）。

## 1. 自动化门禁

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| Java 全量测试 | `apps/console`: `mvn test` | **251 passed / 0 failed / 0 errors** |
| Python 静态检查与测试 | `apps/agent`: `uv run ruff check .` + `uv run pytest -q` | **All checks passed / 93 passed** |
| 前端类型检查、测试、构建 | `apps/frontend`: `npm run typecheck` + `npm run test` + `npm run build` | **typecheck 通过 / 17 文件 132 测试通过 / build 通过（仅 chunk 体积 warning）** |
| OpenSpec 校验 | `openspec validate --all --strict` | **17 passed / 0 failed** |

## 2. 后端验证

- **配置 schema 元数据**：`ConnectorConfigSchemas` 按适配器类型返回字段：`prometheus`（`baseUrl` 必填 + `apiToken` 可选密钥）、`logfile`（`rootDir` 必填）、`ssh-log`（`sshTarget` 必填 + `remoteRoot` 可选）、`docker-state` / `docker-deploy`（`sshTarget` 必填），其他适配器返回空列表。密钥键复用 `ConnectorContext.isSecretKey` 并输出 `secret=true` + `type=password`。
- **连接器视图**：`ConnectorService.ConnectorView` 新增 `configSchema`，`toView` 填充；集成测试确认配置保存后 schema 序列化结果不包含任何配置值（`baseUrl` 与 `apiToken` 明文均不出现），且无 schema 的连接器返回空列表。
- **首次引导状态**：新增 `GET /api/onboarding`（`OnboardingController` + `OnboardingService`），只读按当前登录组织返回 `completed / connectors / topology`：
  - `connectors.ready`：至少一个 `connected` 真实连接器（Mock 状态不计入）；
  - `topology.ready`：最新版本节点数 > 0，且默认组织 1 的 `seed` 版本视为就绪、非默认组织的 `seed` 版本视为未就绪并给出种子提示；
  - `completed = connectors.ready && topology.ready`；
  - `ManagedTopologyService.latestViewOrNull` 只读查询，无版本返回 `null`，不触发种子写入。
- **新增后端测试**（19 个）：
  - `ConnectorConfigSchemasTest`（6）：字段元数据、必填与密钥标记、空 schema、敏感键规则。
  - `ConnectorServiceTest` 新增 1 个：视图返回 schema 且不含配置值。
  - `OnboardingServiceTest`（8）：默认组织 seed 就绪、非默认组织 seed 未就绪、人工拓扑就绪、无连接器/Mock 不算就绪、无版本/空节点未就绪、按当前登录组织计算。
  - `OnboardingControllerTest`（2）：接口信封与两步字段、完成态字段。
  - `OnboardingIntegrationTest`（2，H2）：新组织引导只读且不写入种子拓扑；默认组织内置连接器均带 schema 且 seed 拓扑计为就绪。

## 3. 前端验证

- **类型/API/store**：`types/connector.ts` 新增 `ConnectorConfigField`、`RoutesView` 与 `Connector.configSchema`；新增 `types/onboarding.ts`；`api/client.ts` 新增 `connectors.routes()`、`connectors.updateRoutes()`、`onboarding.status()`；`stores/connectors.ts` 新增 `routes / routesLoading / routesError / routeBusyCap / fetchRoutes / updateRoute`，对数组等异常形状静默置空不误报错误。
- **配置弹窗**：有 schema 时渲染字段表单（必填星号、占位与帮助文本、密钥 password 输入），保存时以原配置 JSON 为底合并仅 schema 字段，未知字段保留、`***` 掩码原样回传；必填为空时阻止请求并展示字段错误（等待 Element Plus 100ms 防抖后断言）；无 schema 仍回退 JSON 文本域与合法性校验。
- **空状态**：保留 `.el-empty` 与「暂无连接器」，新增「查看接入引导」（跳转 `/onboarding`）与「刷新」。
- **路由切换卡片**：展示能力标签、当前路由与可选适配器；管理员切换时发送 `PUT /api/connectors/routes` 并显示「已将…切换为…」，选项随响应更新；非管理员看到只读提示且所有选择控件禁用；路由加载失败展示错误与重试并恢复渲染；既有页面测试的 mock 返回非对象形状时卡片不渲染、不影响其他断言。
- **首次引导页**：新增 `/onboarding` 与导航「开始使用」；展示两步状态、计数与提示、版本来源、完成横幅与「查看事故 / 接入告警（通知记录）」入口，加载失败可重试，按钮跳转覆盖连接器/拓扑/事故/通知页。
- **前端测试**：`connectors.api.test.ts` 9 个、`onboarding.api.test.ts` 2 个、`connectors.page.test.ts` 15 个、`onboarding.page.test.ts` 4 个；全量 17 文件 132 个通过。

## 4. 验收对照

- [x] `GET /api/connectors` 返回的每个连接器带 `configSchema`，真实适配器字段与密钥标记正确，且不含配置值（`ConnectorConfigSchemasTest` + `ConnectorServiceTest` + 集成测试）。
- [x] `GET /api/onboarding` 按当前组织返回两步状态与提示，计数正确；默认组织 seed 拓扑视为就绪、非默认组织 seed 拓扑视为未就绪（`OnboardingServiceTest` + `OnboardingIntegrationTest`）。
- [x] 前端配置弹窗对 schema 连接器渲染字段并可保存，未知字段保留，无 schema 仍可 JSON 编辑（`connectors.page.test.ts`）。
- [x] 连接器空状态包含引导入口；首次引导页可加载、错误重试、展示完成/未完成状态并可跳转（`connectors.page.test.ts` + `onboarding.page.test.ts`）。
- [x] 连接器页可读取并切换当前组织路由，非 admin 禁用；切换成功后显示提示（`connectors.page.test.ts`）。
- [x] Java / Python / 前端全量门禁与 `openspec validate --all --strict` 通过。

## 5. 已知边界与未验证项

- 本轮未启动真实服务与浏览器做人工端到端冒烟：`/api/onboarding` 与 schema 字段经 MockMvc/集成测试验证，前端经 jsdom 组件测试与生产构建验证；真实页面视觉与真实 MySQL/SSH 环境交互未在本轮重新实测。
- 不修改拓扑种子写入逻辑：非默认组织的种子拓扑在引导中仍显示未完成，与拓扑页可见的 6 个实验床节点存在提示上的割裂，已在提示文案中说明待用户编辑或部署同步。
- 配置 schema 目前覆盖 5 种内置真实适配器字段，`log-trace` 与 Mock 适配器无结构化字段，继续使用 JSON 文本域。
- 路由切换要求 admin 角色，后端 `@RequireRole({"admin"})` 校验未改动；前端服务端越权错误按可读失败信息提示。
- 未调用真实大模型与外部服务器，费用 0 元。
