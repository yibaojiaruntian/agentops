# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `connector-instance-routing` 变更（proposal/design/tasks/spec delta）并通过 `openspec validate --all --strict`

## 2. 数据库与后端模型

- [x] 2.1 `infra/db/init.sql` 与 H2 `schema-h2.sql` 增加 `connector.adapter_type/environment` 与 `connector_route.connector_id`；新增幂等 `infra/db/migrate-connector-instance.sql` 并回填内置 `adapter_type`
- [x] 2.2 `Connector`/`ConnectorRoute` 模型、Mapper 接口与 XML 支持新列与按 `adapter_type` 查询；内置同步写入显式 `adapter_type`/`environment`
- [x] 2.3 `ConnectorRoutingService` 支持 `instance:<id>` 目标校验/持久化、默认实例解析、`RoutesView.instances`；保留旧构造/接口兼容

## 3. 后端服务与接口

- [x] 3.1 `ConnectorService` 按路由目标解析具体实例上下文并执行查询/预检；显式实例失败不回退；`auto` 使用各真实适配器默认实例
- [x] 3.2 `POST /api/connectors` 创建实例（管理员、名称/适配器/环境/默认配置校验）；连接器视图返回显式 `adapterType` 与 `environment`；预检 `target` 补充实例信息
- [x] 3.3 后端测试：迁移/模型/同步、多实例创建与校验、实例路由持久化与隔离、按实例执行的查询与预检、非法实例 40001、权限、旧路由兼容

## 4. 前端

- [x] 4.1 类型/API/store 增加实例类型、创建实例接口、`RoutesView.instances` 形状校验与路由目标展示
- [x] 4.2 连接器页新增「新增实例」弹窗；路由矩阵展示实例选项（实例名/环境/适配器类型）；预检弹窗展示目标实例；保持非管理员只读与失败保持逻辑

## 5. 测试与收尾

- [x] 5.1 前端测试：新增实例成功/校验/权限、路由矩阵实例选项、选择实例预检并确认切换、旧路由渲染兼容
- [x] 5.2 全量门禁（Java/前端/Python/OpenSpec）+ 本机迁移与端到端实测（创建第二实例、绑定路由、预检、查询）
- [x] 5.3 更新 README 与 VERIFICATION，归档并提交
