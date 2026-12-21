# Tasks

## 1. 数据库

- [x] 1.1 `infra/db/init.sql`、`apps/console/src/test/resources/schema-h2.sql` 新增 `org_invite` 表
- [x] 1.2 新增幂等迁移脚本 `infra/db/migrate-invites.sql` 并应用到本地 MySQL

## 2. 后端邀请

- [x] 2.1 新增 `OrgInvite` 模型、`OrgInviteMapper` 接口与 XML
- [x] 2.2 新增 `InvitationService`：生成邀请码（AOP-XXXX-XXXX，只存 SHA-256）、列出、撤销、校验/预览、接受（幂等，切换会话当前组织）
- [x] 2.3 新增 `InvitationController`：`POST/GET /api/orgs/{orgId}/invites`、`DELETE /api/orgs/{orgId}/invites/{id}`、`GET /api/invites/{code}`、`POST /api/invites/{code}/accept`
- [x] 2.4 `AuthFilter` 放行 `GET /api/invites/{code}` 预览，accept 仍需登录

## 3. 注册与拓扑修复

- [x] 3.1 `AuthService.register` 支持 `inviteCode`/`orgName`：带邀请码加入目标组织；不带则创建组织并 `ensureOrgInitialized`
- [x] 3.2 `AuthController.RegisterRequest` 透传新字段
- [x] 3.3 修复 `ManagedTopologyService.currentView` 只读事务导致新组织拓扑 500

## 4. 前端

- [x] 4.1 `types/auth.ts`、`api/client.ts`、`stores/auth.ts` 支持邀请与注册新字段；角色缺省改 viewer
- [x] 4.2 `LoginPage.vue` 注册模式增加「创建新组织 / 加入已有组织」二选一、邀请码输入与预览
- [x] 4.3 新增 `JoinPage.vue` 与 `/join` 路由（未登录引导登录后回到确认页）
- [x] 4.4 `OrgMembersPage.vue` 增加邀请管理（生成/复制/撤销），仅 admin 可见

## 5. 测试与验证

- [x] 5.1 Java 新增邀请服务/接口测试与注册邀请码测试；既有测试回归
- [x] 5.2 前端新增/更新测试；`typecheck`、`test`、`build` 通过
- [x] 5.3 本地实测：admin 生成邀请 → 新用户邀请码注册 → 自动进入目标组织 → viewer 只读；`/join` 已登录用户接受邀请；无效邀请码报错
- [x] 5.4 更新 README 与 VERIFICATION.md，归档 change 并提交
