# org-invitations-onboarding 验证记录（2026-12-21）

## 一、实现内容

- **数据库**：`infra/db/init.sql` 与测试 `schema-h2.sql` 新增 `org_invite` 表（org_id、code_hash UNIQUE、role、created_by、expires_at、max_uses、used_count、revoked_at、created_at）；新增幂等迁移脚本 `infra/db/migrate-invites.sql` 并已应用到本地 MySQL（`DESC org_invite` 核验通过）。
- **后端邀请**：
  - `OrgInvite` 模型、`OrgInviteMapper` + XML；
  - `InvitationService`：生成邀请（`AOP-XXXX-XXXX`，只存 SHA-256，明文只在创建响应返回一次）、列出、撤销、公开预览（只返回组织名/角色/有效期，不泄露成员）、接受邀请（幂等，已是成员返回 alreadyMember，成功后把当前会话当前组织切到目标组织）；
  - `InvitationController`：`POST/GET /api/orgs/{orgId}/invites`、`DELETE /api/orgs/{orgId}/invites/{inviteId}`、`GET /api/invites/{code}`、`POST /api/invites/{code}/accept`；
  - `AuthFilter`：`GET /api/invites/{code}` 公开预览放行，`/accept` 仍需登录。
- **注册改造**：`AuthService.register` 支持 `inviteCode` / `orgName`：带有效邀请码时不创建个人组织，以邀请角色加入目标组织并初始化目标组织；不带邀请码时创建自己的组织（默认「{username} 的组织」）并调用 `ensureOrgInitialized`（补上此前非首个用户个人组织不初始化的问题）；无效邀请码在创建用户前即拒绝。
- **拓扑修复**：`ManagedTopologyService.currentView()` 去掉 `readOnly = true`，新组织无版本时懒初始化种子可写库，不再 500。
- **前端**：
  - `types/auth.ts` 增加 `RegisterPayload`、`InvitePreview`、`OrgInviteView`、`CreatedInviteView`、`AcceptInviteResult`；
  - `api/client.ts` 新增 invites / createInvite / revokeInvite / previewInvite / acceptInvite；
  - `stores/auth.ts` 增加 `acceptInvite`（接受后刷新组织并切换当前组织）；角色缺省保留 `admin`（仅未登录/测试场景，登录后由 currentOrg.role 决定）；
  - `LoginPage.vue` 注册模式增加「创建新组织 / 加入已有组织」二选一、邀请码输入与实时预览（组织名 + 角色），支持 `/login?invite=CODE` 预填；
  - 新增 `JoinPage.vue` 与 `/join` 路由：未登录提示先登录（登录后回跳确认页），已登录展示组织名/角色/当前账号，确认后加入并跳事故列表；无效邀请给出可读错误；
  - `OrgMembersPage.vue` 增加邀请管理卡片（仅 admin）：角色、有效期（1/7/30 天）、生成邀请、邀请码与链接展示/复制、邀请列表（角色/有效期/已用/状态/撤销）。

## 二、验证结果

- OpenSpec：`openspec validate --all --strict` 16 passed / 0 failed；同时补写了 `organization-auth` 主规格的 Purpose。
- Java：`mvn test` 通过，共 **206** 个测试（新增 `InvitationServiceTest` 7 个、`AuthAndIsolationTest` 新增邀请接口用例 2 个；既有 197 个回归通过）。
- 前端：`npm run typecheck` 通过；`npm run test` **15 files / 117 tests** 全过（新增邀请相关 5 个）；`npm run build` 通过。
- 本地实测（控制台 8088 + 本地 MySQL + Vite 5173）：
  - alice（默认组织 admin）生成 viewer 邀请 → 返回 `AOP-XXXX-XXXX`；公开预览返回 `valid=true, orgName=默认组织, role=viewer`；邀请列表不含明文 code；
  - 新用户带邀请码注册 → `currentOrg=默认组织, role=viewer, orgs=1`（未创建个人组织）；读事故 200、写事故 403（40301）；
  - 无效邀请码注册 → 40401「邀请码不存在或已失效」，且不创建用户；
  - 新用户（不带邀请码）注册 → 连接器 10 个、拓扑版本 v1（6 节点），拓扑接口 200（此前 500）；
  - 已登录用户 `POST /api/invites/{code}/accept` → 加入为 editor、当前会话组织切到默认组织；重复接受返回 alreadyMember=true；
  - 撤销邀请后预览 `valid=false`、orgName 为空；未登录调用 accept → 401；
  - 浏览器实测：注册页「加入已有组织」预览正常、带邀请码注册后进入默认组织且顶栏显示「只读成员」、组织与成员页邀请管理卡片渲染正常（生成/列表/撤销）。
- 费用：未调用真实大模型，费用 0 元。

## 三、遗留与说明

- 首次引导页（onboarding 清单）与连接器空状态引导按约定留到下一轮，本轮只做邀请表、邀请接口与注册/加入页。
- 邀请码明文只在创建响应返回一次，管理员关闭后需重新生成；本轮不做邀请邮件、申请审批、批量邀请。
- 已注册用户在其他设备上的旧会话不会自动切换当前组织；接受邀请只切当前 token 对应会话。
- 测试产生的临时用户/组织/邀请已清理，本地库恢复为 alice / bob / KuangYiWei 三个账号。
