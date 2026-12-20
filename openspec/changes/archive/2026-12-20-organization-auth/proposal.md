# Proposal

## Why

控制面目前没有任何登录与会话机制：所有接口匿名可调，事故、报告、连接器配置对任何访问者完全开放；`user` 表只有一张空壳。参考 Aurora（组织 + 角色）与 Agent Py（可撤销不透明会话 + 归属隔离）后，需要为控制面补齐「用户注册登录 → 组织与成员 → 组织内角色 → 按组织隔离业务数据 → 基础资源限制」的最小闭环，既能支撑多成员协作演示，也不给个人开发者增加负担（注册即拥有个人组织并成为 admin）。

## What Changes

- **用户与认证**：注册、登录、登出、当前用户接口；密码使用 BCrypt 哈希；登录签发可撤销的不透明 Bearer token，数据库只存 SHA-256；会话 7 天有效并滑动更新；登录失败对不存在用户做恒定耗时校验；登录失败限流与单用户会话上限。
- **组织与成员**：新增 `organization`、`org_member`、`auth_session` 表；用户注册自动创建个人组织并成为 admin；首个注册用户加入默认组织（兼容现有历史数据）；支持创建组织、按用户名添加成员、修改角色、移除成员；组织内角色为 `admin` / `editor` / `viewer` 三级。
- **权限**：新增认证过滤器与 `@RequireRole` 注解；读接口登录即可，写接口要求 editor 以上，成员管理、组织设置、连接器配置/连接/断开、拓扑回滚要求 admin；未认证返回 40101，越权返回 40301；公开白名单仅登录/注册、健康检查、告警 webhook、内部回调与 Agent 工具网关。
- **组织隔离**：`incident`、`connector`、`topology_version` 增加 `org_id`；事故列表/详情/报告/证据/通知/诊断均按当前组织过滤，跨组织访问返回 404；连接器与拓扑按组织独立维护（新组织自动 seed 内置连接器与拓扑种子）；告警 webhook 归入默认组织；Agent 工具网关按事故所属组织选择连接器配置。
- **资源限制**：组织级同时运行诊断任务上限、每日 LLM 预算上限；用户级登录失败限流与有效会话上限；超限返回可读业务错误。
- **前端**：新增登录/注册页（独立全屏视觉）、组织切换、成员管理页、当前用户与退出入口；统一请求头携带 `Authorization` 与 `X-Org-Id`；路由守卫与 401 跳转；按角色隐藏/禁用写操作。

## Capabilities

### New Capabilities

- `organization-auth`：用户认证、组织与成员、三级角色权限、组织隔离与资源限制的接口与页面契约。

### Modified Capabilities

无。

## Impact

- 数据库：`init.sql` 与测试 `schema-h2.sql` 新增 `organization`、`org_member`、`auth_session`；`user` 增加 `enabled`；`incident`、`connector`、`topology_version` 增加 `org_id`；提供本地迁移脚本 `infra/db/migrate-auth.sql`。
- 后端：新增 auth/org 模型、Mapper、Service、Controller、过滤器与拦截器；改造事故、连接器、通知、拓扑、诊断、工具网关按组织隔离；`pom.xml` 增加 `spring-security-crypto`。
- 前端：新增 auth store、登录/注册页、成员页、路由守卫、API 请求头与 401 处理；现有页面按角色控制写操作。
- 测试：新增认证、权限、隔离、配额测试；现有 Java/前端测试适配。
- 费用：不调用真实大模型，费用 0 元。
