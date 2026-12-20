# Tasks

## 1. 数据库与配置

- [x] 1.1 `init.sql` 与测试 `schema-h2.sql` 新增 `organization` / `org_member` / `auth_session`；`user` 增加 `enabled`；`incident` / `connector` / `topology_version` 增加 `org_id` 与唯一键调整；提供 `infra/db/migrate-auth.sql`
- [x] 1.2 `ProjectConfig` 增加 quota 配置读取；`project.template.json` 增加 `quota` 段；`pom.xml` 增加 `spring-security-crypto`

## 2. 后端认证与组织

- [x] 2.1 新增 `Organization` / `OrgMember` / `AuthSession` 模型、Mapper 与 XML；`User` 增加 enabled
- [x] 2.2 `AuthService`：注册（首个用户入默认组织，其余建个人组织）、登录（BCrypt + dummy 校验）、登出、me、token 解析与滑动续期、会话上限
- [x] 2.3 `AuthContext`、`AuthFilter`、`RequireRole`、`AuthInterceptor`、`WebConfig`；`ErrorCode` 增加 AUTH_FORBIDDEN / TOO_MANY_REQUESTS
- [x] 2.4 `OrganizationService` 与 `OrganizationController`：我的组织、创建组织、成员列表/添加/改角色/移除（最后一个 admin 保护）
- [x] 2.5 `AuthController`：register/login/logout/me；`QuotaService`：登录失败限流、并发诊断、每日预算

## 3. 后端组织隔离

- [x] 3.1 事故：`IncidentMapper` 与 `IncidentService` 按 org 查询/新建/合并；`AlertService` 合并按 org；通知与告警查询按 org
- [x] 3.2 连接器：`ConnectorMapper` / `ConnectorService` 按 org 列表、seed、配置、连接、查询；`AgentToolController` 按事故 org 查询
- [x] 3.3 拓扑：`TopologyVersionMapper` / `ManagedTopologyService` / `TopologySyncService` / `TopologyService` 按 org 读写与 seed
- [x] 3.4 `DiagnosisRunService.submit` 校验组织归属与配额；写接口加 `@RequireRole`

## 4. 前端

- [x] 4.1 `types/auth.ts`、`stores/auth.ts`、API 客户端携带 Authorization/X-Org-Id 与 401 处理
- [x] 4.2 `pages/LoginPage.vue`（美观的全屏登录/注册）、`pages/OrgMembersPage.vue`、路由守卫与 `App.vue` 用户区/组织切换
- [x] 4.3 现有页面按角色控制写操作；前端测试与 typecheck/test/build

## 5. 测试与验证

- [x] 5.1 Java 新增认证、权限、隔离、配额测试；既有测试回归通过
- [x] 5.2 前端测试通过；本机实测注册/登录/切组织/跨组织 404/角色 403/登出
- [x] 5.3 更新 README 与 VERIFICATION.md，归档 change 并提交
