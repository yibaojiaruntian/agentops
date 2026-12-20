# organization-auth 验证记录（2026-12-20）

## 一、实现内容

- **数据库**：`infra/db/init.sql` 与测试 `schema-h2.sql` 新增 `organization` / `org_member` / `auth_session`；`user` 增加 `enabled`；`incident` / `connector` / `topology_version` 增加 `org_id`（connector 唯一键改为 `(org_id, name)`，topology_version 唯一键改为 `(org_id, version_no)`）；新增幂等迁移脚本 `infra/db/migrate-auth.sql`（已应用到本地 MySQL 并核验字段）。
- **认证**：`AuthService`（BCrypt 密码、可撤销不透明 token 只存 SHA-256、7 天滑动过期、每用户最多 5 个有效会话、登录失败 5 分钟 10 次限流、不存在用户恒定耗时校验）；`AuthFilter` 解析 Bearer 与 `X-Org-Id` 写入 `AuthContext`，公开白名单（登录/注册、健康检查、告警 webhook、内部回调、Agent 工具网关）；`AuthController` 提供 register/login/logout/me 与组织成员接口。
- **组织与权限**：`OrganizationService` 支持创建组织（自动 seed 连接器与拓扑）、成员列表、按用户名添加、改角色、移除并保护最后一个 admin；`@RequireRole` + `AuthInterceptor` 控制写接口：写操作要求 admin/editor，连接器配置/连接/断开/路由与拓扑回滚要求 admin；`ErrorCode` 新增 40301 / 42901。
- **组织隔离**：事故列表/详情/报告/证据/通知/诊断按当前组织过滤，跨组织返回 40401；连接器与拓扑版本按组织读写；告警 webhook 归默认组织；Agent 工具网关按 `X-Incident-Id` 对应事故的组织查询连接器；`QuotaService` 校验组织并发诊断上限（2）与每日预算（5 元）。
- **前端**：`stores/auth.ts`（token/组织持久化、请求头注入、401 清会话）、`pages/LoginPage.vue`（全屏品牌分栏 + 登录/注册切换 + 表单校验 + 错误提示）、`pages/OrgMembersPage.vue`（成员列表/添加/改角色/移除/创建组织）、路由守卫与 `/login?redirect=`、`App.vue` 顶部组织切换/角色徽标/用户/退出；事故/拓扑/连接器/复核页按角色隐藏或禁用写操作。

## 二、验证结果

- OpenSpec：`openspec validate --all --strict` 15 passed / 0 failed。
- Java：`mvn test` 通过（新增 `AuthServiceTest` 7 个、`AuthAndIsolationTest` 4 个；既有测试回归通过）。
- 前端：`npm run typecheck`、`npm run test`（15 files / 112 tests，新增 `tests/auth.test.ts` 6 个）、`npm run build` 通过。
- 本地实测（控制台 8088 + 本地 MySQL）：
  - 未带 token 访问 `/api/incidents` → 401 / 40101；
  - 注册 alice 进入默认组织（admin），注册 bob 自动创建个人组织（admin）；
  - alice 在默认组织创建事故 9008，bob 访问该事故 → 40401；bob 列表为空；
  - alice 把 bob 加入默认组织为 viewer：bob 可读该组织事故，创建事故返回 403；
  - bob 携带不属于自己的 `X-Org-Id` 访问 → 40301「当前用户不属于该组织」；
  - 登出后原 token 访问 `/api/auth/me` → 40101。
- 费用：本轮未调用真实 LLM，费用 0 元。

## 三、遗留与说明

- 现有历史数据（事故 9007/9004 等）归属默认组织，由首个注册用户（admin）管理。
- 默认组织 id 由数据库自增生成，本地迁移已显式写入 id=1；新库 `init.sql` 启动时由 `AuthService.ensureDefaultOrg` 创建。
- 前端登录页为独立全屏视觉，未使用图片资源；已通过组件测试与类型检查，未做浏览器截图验收。
- 登录失败限流计数在进程内存中，重启清零；仅单实例部署适用。
