# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `route-switch-preflight` 变更（proposal/design/tasks/spec delta）并通过 `openspec validate --all --strict`

## 2. 后端预检接口

- [x] 2.1 `ConnectorRoutingService` 提供统一的路由目标校验（复用能力/适配器支持校验），保持既有 `update` 行为
- [x] 2.2 `ConnectorService` 抽出按路由执行的查询分发，新增只读 `previewQuery` 与 `preflightRoute`（示例默认值、目标解析/探活、当前与目标试查摘要、`switchable/blockingReason`）
- [x] 2.3 `ConnectorController` 新增管理员接口 `POST /api/connectors/routes/preflight`
- [x] 2.4 后端测试：预检通过返回对比与 switchable；目标探测失败/试查失败阻断；非法能力/适配器报错；预检不修改路由与连接器状态；权限（非管理员 403）与默认示例/不回显配置

## 3. 前端预检弹窗

- [x] 3.1 `types/connector.ts` / `api/client.ts` / `stores/connectors.ts` 增加预检类型、接口与形状校验，移除切换响应的本地乐观兜底
- [x] 3.2 `ConnectorsPage.vue` 路由切换改为预检弹窗：展示目标探测与试查对比、阻断原因、重试预检、确认后 PUT、取消保持原路由
- [x] 3.3 前端测试：管理员选择后调用预检且不立即 PUT、确认后 PUT 并提示；阻断时禁用确认不 PUT；预检接口失败可重试；PUT 失败保持原路由；非管理员只读不变

## 4. 验证与收尾

- [x] 4.1 前端 typecheck / test / build、Java 全量测试、Python 门禁、OpenSpec 校验通过
- [x] 4.2 控制台接口与页面端到端实测（成功预检、目标不可达阻断、切换失败保持路由）
- [x] 4.3 更新 README 与 VERIFICATION，归档并提交
