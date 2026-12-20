# Design

## Context

- 控制面 Spring Boot 8088 + Vue3 5173 + MySQL，当前无认证；`user` 表仅有 username/password_hash/display_name/email。所有 Controller 直接暴露；Python 通过内部令牌回调 `/api/internal/runs/**`，工具调用走 `/api/agent/tools/**` 无用户令牌。
- 调研结论：Aurora 采用组织 + Casbin 域 RBAC + PostgreSQL RLS + NextAuth；Agent Py 采用单用户租户（`owner_user_id`）+ Argon2 + 可撤销不透明 token。本项目取轻量底座 + 组织维度：不引 Casbin、RLS、JWT 刷新轮换。

## Goals / Non-Goals

**Goals:**
- 注册即用：个人开发者注册后自动拥有个人组织并是 admin；首个用户加入默认组织以承接现有数据。
- 组织内三级角色：admin（成员/组织/连接器配置/拓扑回滚 + 全部写）、editor（事故/诊断/复核/拓扑编辑/数据查询）、viewer（只读）。
- 业务数据按组织隔离，跨组织访问返回 404。
- 基础资源限制：登录限流、会话上限、并发诊断上限、组织每日预算。

**Non-Goals:**
- 不做邀请邮件/链接、SSO、OAuth、密码找回、邮箱验证。
- 不做 Casbin、行级安全 RLS、多角色自定义权限点、组织间共享。
- 不做按用户隔离连接器（连接器与拓扑属组织资产）。

## Decisions

### 数据模型
- `organization(id, name, slug UNIQUE, owner_user_id, created_at, updated_at)`。
- `org_member(id, org_id, user_id, role, created_at)`，唯一 `(org_id, user_id)`，role ∈ admin/editor/viewer。
- `auth_session(id, user_id, current_org_id, token_hash CHAR(64) UNIQUE, created_at, last_seen_at, expires_at, revoked_at)`。
- `user` 增加 `enabled TINYINT NOT NULL DEFAULT 1`。
- `incident` / `connector` / `topology_version` 增加 `org_id BIGINT NOT NULL DEFAULT 1`；connector 唯一键改 `(org_id, name)`；topology_version 唯一键改 `(org_id, version_no)`。`alert`/`diagnosis_*`/`evidence`/`notification` 通过 incident 归属。
- 默认组织：启动时若不存在 id=1 的组织则写入 `默认组织`（slug=default）。首次注册（user 表为空）加入默认组织为 admin；之后注册创建个人组织。

### 认证
- `AuthService`：BCrypt 哈希（`spring-security-crypto`）；注册校验用户名 3-64（字母数字下划线连字符）、密码 ≥ 8、displayName 非空；登录对不存在用户执行一次 BCrypt 校验（固定假哈希）防时序枚举；token 为 `SecureRandom` 32 字节 Base64URL，无填充，库中存 SHA-256 hex；有效期 7 天，每次请求滑动更新 last_seen_at；登出置 revoked_at；每用户最多 5 个有效会话，超出时撤销最旧。
- `AuthFilter`（OncePerRequestFilter）：白名单 `/api/auth/login`、`/api/auth/register`、`/api/health`、`/api/webhook/**`、`/api/internal/**`、`/api/agent/tools/**`、静态资源；其余解析 Bearer，校验会话与用户 enabled，读取 `X-Org-Id`（缺省用会话 current_org_id），校验成员关系后写入 `AuthContext`；失败直接写 401 信封（code 40101）。
- `AuthInterceptor`：读取 handler 方法/类上的 `@RequireRole`，不满足抛 `BusinessException(AUTH_FORBIDDEN)`（40301/403）。注解：`@RequireRole({"admin","editor"})` 等；无注解默认已登录可访问。
- 公开接口：`POST /api/auth/register|login`、`POST /api/auth/logout`、`GET /api/auth/me`（需登录）。

### 组织与成员接口
- `POST /api/auth/register`、`POST /api/auth/login` → `{token, user:{id,username,displayName,email}, orgs:[{id,name,role}], currentOrg:{id,name,role}}`。
- `POST /api/auth/logout` → `{ok:true}`；`GET /api/auth/me` → `{user, orgs, currentOrg}`。
- `GET /api/orgs` → 我的组织列表；`POST /api/orgs`（任意登录用户）→ 创建组织并成为 admin；`POST /api/orgs/{id}/join` 不做。
- `GET /api/orgs/{orgId}/members`（成员可见）→ `[{userId,username,displayName,role,joinedAt}]`；`POST /api/orgs/{orgId}/members {username, role}`（admin）→ 添加已注册用户；`PATCH /api/orgs/{orgId}/members/{userId} {role}`（admin，不能降级最后一个 admin）；`DELETE /api/orgs/{orgId}/members/{userId}`（admin，不能移除最后一个 admin）。

### 组织隔离
- `AuthContext` ThreadLocal：userId/username/displayName/orgId/role；未设置时回退默认组织 1（系统上下文/单测），Web 请求由过滤器保证已设置。
- `IncidentService.require(id)` 按当前 org 查询 `selectByIdAndOrg`，不存在抛 404；`listGrouped`、`createOrReuse`（按指纹/服务合并均带 org）、`countAll` 按 org；新建事故写 org_id。
- `ConnectorService` 所有查询/保存/连接按 org；`syncBuiltins(orgId)` 按组织 seed 10 个内置连接器；`query(capability, request, orgId)` 使用该组织连接器配置（AgentToolController 从事故 orgId 解析，无事故用默认组织）。
- `ManagedTopologyService` 按 org 读写版本（`selectLatest(orgId)` 等），种子按组织首次生成；拓扑同步状态为控制面全局运维信息（单一 SSH 目标），保持单行；手动同步写入当前组织拓扑。
- `NotificationService.list` 按当前组织过滤（关联 incident.org_id）；`AlertWebhookController.list` 校验 incidentId 属于当前组织。
- `DiagnosisRunService.submit` 通过 org 化 require 校验事故；内部回调接口保持 X-Internal-Token。

### 资源限制
- 登录失败限流：内存 Map，用户名 5 分钟内失败 ≥10 次返回业务错误（42901/429）；成功登录清零。
- 有效会话上限：5 个/用户（登录时撤销最旧）。
- 并发诊断：每组织 RUNNING/PENDING 任务数上限 `quota.maxConcurrentDiagnosis`（默认 2），超限抛业务冲突/429。
- 每日预算：组织当天 `diagnosis_report.cost` 之和上限 `quota.dailyBudgetYuan`（默认 5.0），超限拒绝提交诊断。配置在 `project.template.json` 的 `quota` 段，可读取覆盖。

### 前端
- `stores/auth.ts`：token/user/orgs/currentOrg 存 localStorage；`login/register/logout/fetchMe/switchOrg`；请求封装自动带 `Authorization` 与 `X-Org-Id`，401 清状态跳 `/login?redirect=`。
- `pages/LoginPage.vue`：全屏左右分栏（左侧品牌与能力卖点渐变背景，右侧登录/注册切换表单，Element Plus 表单校验，错误提示，提交 loading，登录成功回跳 redirect）。
- `pages/OrgMembersPage.vue`：组织信息、成员表格（用户名/昵称/角色/加入时间）、添加成员（用户名+角色）、改角色、移除、创建组织；仅 admin 可操作。
- 路由守卫：`meta.requiresAuth` 未登录跳 `/login?redirect=...`；`meta.roles` 不满足回事故列表；`App.vue` 顶部显示组织切换、当前用户、角色徽标、退出；侧栏「组织成员」仅 admin 显示；viewer/editor 的写操作按钮禁用或隐藏。
