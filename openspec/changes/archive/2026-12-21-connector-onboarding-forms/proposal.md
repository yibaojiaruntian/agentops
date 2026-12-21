# Proposal

## Why

连接器运行时隔离（Phase 1）已落地，但新用户进入系统仍面对三处断层：

- 连接器配置弹窗只有原始 JSON 文本域，用户不知道每个适配器需要哪些键、哪些是密钥，容易写错格式或漏填；
- 缺少首次引导与空状态说明，新工作空间不知道第一步该配置连接器、第二步该确认拓扑，界面只显示卡片或空白；
- 后端已有按组织持久化的路由接口，但前端没有切换入口，多数据源演示只能依赖脚本。

本变更补齐连接器配置 schema 表单、首次引导页、连接器空状态引导与多源路由切换界面，让真实用户可自助完成接入。

## What Changes

- 后端连接器视图新增 `configSchema` 表单元数据（键、标签、是否必填、是否密钥、占位提示），按适配器类型返回；密钥字段由统一敏感键规则标记，schema 不包含任何配置值。
- 新增 `GET /api/onboarding` 返回当前组织首次引导状态（连接器是否就绪、拓扑是否就绪、计数与提示）。
- 前端新增「开始使用」首次引导页与导航入口；连接器空状态增加接入引导入口。
- 连接器配置弹窗按 schema 渲染字段表单，保留未知字段与掩码语义；无 schema 时退回 JSON 文本域。
- 连接器页新增「数据源路由切换」卡片，展示各能力当前路由与可选适配器，admin 可切换并即时保存到当前组织。
- 不修改认证/组织模型，不新增外部适配器，不改变现有连接器接口路径与返回信封（仅新增字段）。

## Capabilities

- Modified: `connector-registry`（配置表单元数据、路由切换界面）
- Added: `workspace-onboarding`（首次引导状态与页面）

## Impact

- 后端：`ConnectorService.ConnectorView` 增加 `configSchema` 字段；新增 `ConnectorConfigSchemas` / `OnboardingService` / `OnboardingController`。
- 前端：`ConnectorsPage.vue`、`App.vue`、`router/index.ts`、`api/client.ts`、`stores/connectors.ts`、`types/connector.ts`、新增 `OnboardingPage.vue` 与 onboarding 类型。
- 费用：0 元（不调用大模型）。
