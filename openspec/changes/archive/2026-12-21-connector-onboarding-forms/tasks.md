# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `connector-onboarding-forms` 变更并通过 `openspec validate --all --strict`

## 2. 后端：配置 schema 与首次引导

- [x] 2.1 新增 `ConnectorConfigField` 与 `ConnectorConfigSchemas`（按适配器类型提供字段元数据，密钥标记复用 `ConnectorContext.isSecretKey`）
- [x] 2.2 `ConnectorService.ConnectorView` 增加 `configSchema` 并在 `toView` 填充；不输出配置值
- [x] 2.3 新增 `OnboardingService` 与 `OnboardingController`（`GET /api/onboarding`，按当前组织计算连接器/拓扑就绪状态与提示）
- [x] 2.4 后端测试：schema 字段/密钥标记、引导状态就绪规则（含非默认组织 seed 拓扑不算就绪）、控制器响应

## 3. 前端：配置表单、空状态与首次引导页

- [x] 3.1 `types/connector.ts` 增加 `ConnectorConfigField`、`RoutesView`；新增 `types/onboarding.ts`
- [x] 3.2 `api/client.ts` 增加 `connectors.routes` / `updateRoutes` 与 `onboarding.status`
- [x] 3.3 `stores/connectors.ts` 增加路由状态与加载/切换方法；`ConnectorsPage.vue` 配置弹窗按 schema 渲染字段表单（保留未知字段与掩码；无 schema 退回 JSON 文本域）
- [x] 3.4 `ConnectorsPage.vue` 空状态增加「查看接入引导 / 刷新」入口；新增「数据源路由切换」卡片（admin 可切换、非 admin 禁用、错误重试）
- [x] 3.5 新增 `OnboardingPage.vue`、路由 `/onboarding`、`App.vue` 导航「开始使用」
- [x] 3.6 前端测试：schema 表单渲染与保存载荷、空态引导、路由读取/切换、引导页加载/错误/完成状态与跳转

## 4. 文档与验证

- [x] 4.1 更新 README（配置 schema、首次引导、路由切换界面、接口清单）
- [x] 4.2 全量门禁：Java `mvn test`、Python `ruff + pytest`、前端 `typecheck/test/build`、`openspec validate --all --strict`
- [x] 4.3 写 `VERIFICATION.md` 并归档 change、提交
