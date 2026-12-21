# Proposal

## Why

用户实测注册后发现两个产品级缺口：新用户注册后只得到一个空的「个人空间」，没有任何下一步引导；想以 viewer 身份加入已有组织的人没有路径——只能先注册、再让管理员按用户名查找添加。上一轮调研（Aurora 与 AgentOps 审计）确认了这两个问题，并已产出原型（注册/加入二选一、邀请链接确认页、首次引导）。本轮按原型落地最小闭环：**邀请表、邀请接口、注册/加入页**，并把注册后创建的个人组织正确初始化。

## What Changes

- **邀请数据模型**：新增 `org_invite` 表（邀请码哈希、组织、角色、创建人、有效期、最大使用次数、已用次数、撤销时间）。邀请码明文只在创建时返回一次，库中只存 SHA-256。
- **邀请管理接口**（admin）：生成邀请（指定角色与有效期，默认 viewer / 7 天）、列出组织邀请、撤销邀请。
- **邀请预览与接受**：`GET /api/invites/{code}` 返回组织名与目标角色（公开，不泄露成员/事故）；`POST /api/invites/{code}/accept` 让已登录用户以邀请角色加入组织，并把当前会话的当前组织切到目标组织。
- **注册支持加入已有组织**：注册请求新增可选 `inviteCode`；带邀请码时不再创建个人组织，而是以邀请角色加入目标组织；不带时创建自己的组织（组织名可选，默认「{username} 的组织」）。非首个用户创建的组织同样初始化内置连接器与拓扑种子。
- **修复拓扑 500**：新组织在无版本时打开拓扑页触发只读事务内写库；调整为写事务懒初始化，保证新用户能正常打开拓扑页。
- **前端**：
  - 注册页新增「创建新组织 / 加入已有组织」二选一；选择加入时输入邀请码并预览组织名与角色；
  - 新增 `/join` 邀请链接确认页（未登录先登录，确认后加入并切换组织）；
  - 组织与成员页新增邀请管理（生成/复制链接/撤销），仅 admin 可见；
  - 角色缺省值从 `admin` 改为 `viewer`，避免未加载时短暂暴露管理入口。

## Capabilities

### New Capabilities

- `org-invitations`：组织邀请码/邀请链接的生成、预览、接受与撤销；注册时通过邀请码加入已有组织。

### Modified Capabilities

- `organization-auth`：注册不再一律创建个人组织；新增邀请加入路径；新组织初始化连接器与拓扑；拓扑懒初始化修复。

## Impact

- 数据库：`init.sql`、`schema-h2.sql` 新增 `org_invite`；新增迁移脚本 `infra/db/migrate-invites.sql`。
- 后端：新增 `OrgInvite` 模型/Mapper/XML、`InvitationService`、`InvitationController`；改造 `AuthService.register`、`AuthController`；修复 `ManagedTopologyService.currentView`。
- 前端：改造 `LoginPage.vue`、`stores/auth.ts`、`api/client.ts`、`types/auth.ts`、`OrgMembersPage.vue`；新增 `JoinPage.vue` 与 `/join` 路由；新增前端测试。
- 测试：新增邀请服务/接口测试与前端测试；既有 Java/前端测试回归。
- 费用：不调用真实大模型，费用 0 元。
