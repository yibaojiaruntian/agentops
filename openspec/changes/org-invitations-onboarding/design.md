# Design

## Context

- 现有认证：`AuthService.register` 首个用户加入默认组织，后续用户创建「{username} 的个人空间」；成员只能由 admin 按用户名添加；角色 admin/editor/viewer。
- 原型已确认：注册时「创建新组织 / 加入已有组织」二选一；邀请码可预览组织与角色；邀请链接 `/join?code=xxx` 确认后加入并切换组织。
- 本轮只做「邀请表 + 邀请接口 + 注册/加入页」，首次引导页与连接器空状态引导留待下一轮。

## Goals / Non-Goals

**Goals:**
- 管理员可生成/撤销邀请码（指定角色、有效期），可复制邀请链接；
- 新用户可用邀请码注册并直接加入已有组织，角色以邀请为准；
- 已注册用户可打开 `/join?code=xxx` 确认加入；
- 接受邀请后当前组织自动切换到目标组织；
- 新组织（含非首个用户创建的组织）正确初始化连接器与拓扑，拓扑页不再 500。

**Non-Goals:**
- 不做邀请邮件、邮箱验证、申请加入/管理员审批队列；
- 不做首次引导清单（onboarding）与连接器空状态改造（下一轮）；
- 不做组织转让/退出组织、成员被移除后的自动回退；
- 不做邀请链接的图形化二维码、批量邀请。

## Decisions

### 数据模型
```sql
org_invite (
  id BIGINT PK AUTO_INCREMENT,
  org_id BIGINT NOT NULL,
  code_hash CHAR(64) NOT NULL UNIQUE,
  role VARCHAR(16) NOT NULL DEFAULT 'viewer',
  created_by BIGINT NOT NULL,
  expires_at DATETIME NOT NULL,
  max_uses INT NOT NULL DEFAULT 0,
  used_count INT NOT NULL DEFAULT 0,
  revoked_at DATETIME,
  created_at DATETIME NOT NULL
)
```
- `max_uses = 0` 表示不限次数；本轮接口默认 0。
- 邀请码：`SecureRandom` 生成 8 字节，Base64URL 无填充后取 10 位大写字母数字，格式 `AOP-XXXX-XXXX`；库中只存 SHA-256。
- 有效性：未撤销、未过期、`max_uses = 0 或 used_count < max_uses`。
- 邀请列表返回 `code` 字段为空（明文只在创建时返回一次）；返回 `role`、`expiresAt`、`usedCount`、`maxUses`、`revokedAt`、`createdBy`。

### 接口
- `POST /api/orgs/{orgId}/invites {role?, expiresInDays?}`（admin）→ `{id, orgId, code, role, expiresAt, maxUses, usedCount, createdAt}`。
- `GET /api/orgs/{orgId}/invites`（admin）→ 邀请列表（不含明文 code）。
- `DELETE /api/orgs/{orgId}/invites/{inviteId}`（admin）→ `{ok:true}`，置 `revoked_at`。
- `GET /api/invites/{code}`（公开，加入 AuthFilter 白名单）→ `{orgId, orgName, role, expiresAt, valid}`；无效/过期返回 40401 或 `valid=false` 且不泄露成员。
- `POST /api/invites/{code}/accept`（需登录）→ 加入组织（已是成员则幂等），把当前会话 `current_org_id` 切到目标组织，返回 `{org:{id,name,role}, alreadyMember:boolean}`。

### 注册
- `RegisterCommand` 增加 `inviteCode`、`orgName`。
- 带 `inviteCode`：校验邀请有效 → 创建用户 → 以邀请角色加入邀请组织（不创建个人组织）→ 初始化目标组织（幂等）→ 签发会话（当前组织=目标组织）。
- 不带 `inviteCode`：首个用户加入默认组织（admin）；其余用户创建组织（名称 = `orgName` 或 `{username} 的组织`），并调用 `ensureOrgInitialized`。
- 邀请码无效/过期：返回 40001/40401 可读错误，不创建用户（事务回滚）。

### 拓扑修复
- `ManagedTopologyService.currentView()` 去掉 `readOnly=true`（或改为调用写事务的 `current()` 后再构造视图），保证无版本时懒初始化种子可写库。

### 认证与上下文
- `AuthFilter` 白名单增加 `/api/invites/`（仅 GET 预览公开；accept 需要登录——可在 Controller 内校验，或白名单只匹配 GET 路径；实现时白名单用 `/api/invites/` 并在 accept 接口读取 Authorization 手动校验会复杂，改为：白名单只加 `/api/invites/` 且 accept 接口要求 `@RequireRole` 无效因为未认证。**实现决定**：过滤器白名单精确到 GET 预览——`/api/invites/` 前缀放行，但 `InvitationController.accept` 内通过 `AuthContext` 判空返回 40101？不行，AuthContext 不会设置。**最终决定**：把 accept 做成 `POST /api/invites/{code}/accept`，AuthFilter 对该路径不白名单；预览用 `GET /api/invites/{code}` 白名单前缀。白名单匹配需要区分方法：在 `AuthFilter.isPublic` 中对 `/api/invites/` 仅当 `GET` 且路径不是 `/accept` 时放行。```实现时用 path + method 判断```。
- 注册接口公开；带邀请码注册后返回的 `currentOrg` 为目标组织，`orgs` 只含该组织（新用户未加入其他组织）。

### 前端
- `types/auth.ts`：`RegisterPayload` 增加 `inviteCode?`、`orgName?`；新增 `InvitePreview`、`OrgInviteView`、`AcceptInviteResult`。
- `stores/auth.ts`：`register(payload)` 透传新字段；角色缺省改为 `viewer`；新增 `acceptInvite(code)`（调用 API 后 `fetchMe` 并切到目标组织）。
- `LoginPage.vue`：注册模式增加「创建新组织 / 加入已有组织」二选一；加入模式显示邀请码输入与预览；注册成功按结果进入工作台；若 URL 带 `?invite=` 预填。
- `JoinPage.vue`：读取 `route.query.code`，未登录跳 `/login?redirect=/join?code=...`；登录后展示组织名、角色、当前账号，确认调用 accept 并切换组织后跳 `/incidents`。
- `OrgMembersPage.vue`：新增邀请管理卡片（仅 admin）：角色下拉（默认 viewer）、有效期（7 天）、生成邀请、列表（角色/过期时间/已用/状态/复制链接/撤销）。
- 路由：新增 `/join`，`meta.public = true`？未登录时页面本身要展示登录引导，设为公开页并在页面内处理未登录状态；或设为 `requiresAuth` 并 redirect 到登录页带 redirect。采用 `public: true` + 页面内判断未登录显示“请先登录”按钮跳 `/login?redirect=/join?code=...`，登录后回到确认页。

## Risks / Trade-offs

- 邀请码明文只在创建时返回，管理员关掉弹窗后无法再次查看，只能重新生成；这是安全默认。
- 注册带邀请码时若邀请失效，事务回滚不创建用户，前端提示重新获取邀请。
- 已注册用户接受邀请后，当前会话切换组织；其他已登录会话不强制切换（下次登录默认取第一个组织，可能需要用户手动切换）——本轮不做全局会话刷新。
- 拓扑修复只去掉只读事务，不改变种子内容（实验床拓扑仍是默认种子）；个性化拓扑留待后续。
