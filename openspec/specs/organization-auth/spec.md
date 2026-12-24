# organization-auth Specification

## Purpose
定义 AgentOps 控制面的用户认证、组织与成员、三级角色权限、组织隔离与基础资源限制的接口与页面契约，作为多成员协作与数据隔离的规范基线。

## Requirements

### Requirement: 用户注册与登录
系统 SHALL 提供注册、登录、登出与当前用户接口。注册 MUST 校验用户名唯一且符合安全字符集、密码至少 8 位；密码 MUST 使用 BCrypt 哈希存储；登录 MUST 签发可撤销的不透明 Bearer token，数据库 MUST 只保存 token 的 SHA-256 哈希；会话 MUST 有有效期并在每次请求时滑动续期；登出 MUST 立即使 token 失效；登录失败 MUST 对不存在的用户执行恒定耗时校验，不得在响应中区分「用户不存在」与「密码错误」；系统 MUST NOT 在接口响应、日志或数据库中返回明文密码或明文 token。

#### Scenario: 注册并自动加入组织
- **WHEN** 新用户提交合法用户名与密码注册
- **THEN** 创建用户与个人组织，用户成为该组织 admin，返回 token、用户信息与组织列表

#### Scenario: 登录成功与失败
- **WHEN** 用户以正确密码登录，或以错误密码/不存在用户名登录
- **THEN** 正确密码返回 token 与组织列表；失败返回 40101 且不暴露用户是否存在

#### Scenario: 登出后 token 失效
- **WHEN** 用户登出后携带原 token 访问受保护接口
- **THEN** 返回 40101 未认证

### Requirement: 认证过滤与白名单
系统 SHALL 对所有 `/api/**` 接口执行认证过滤，仅放行登录、注册、健康检查、告警 webhook、内部回调与 Agent 工具网关；未携带有效 token 的请求 MUST 返回 40101；请求 MUST 支持 `X-Org-Id` 指定当前组织，服务端 MUST 校验当前用户是该组织成员，非成员 MUST 被拒绝。

#### Scenario: 未登录访问受保护接口
- **WHEN** 未携带 token 访问事故列表
- **THEN** 返回 40101 未认证

#### Scenario: 非组织成员访问组织数据
- **WHEN** 用户携带自己不属于的组织 ID 访问该组织的事故
- **THEN** 返回 40301 或 40401，不返回该组织数据

### Requirement: 组织与成员管理
系统 SHALL 维护组织与组织成员关系，成员角色 MUST 为 `admin`、`editor`、`viewer` 之一；用户注册 MUST 在未携带邀请码时创建自己的组织并成为 admin（首个注册用户 MUST 加入默认组织并成为 admin 以承接已有数据），携带有效邀请码时 MUST 以邀请角色加入邀请所属组织而不创建个人组织；组织 admin MUST 能按用户名添加成员、修改成员角色、移除成员；系统 MUST NOT 允许降级或移除组织的最后一个 admin；非 admin MUST NOT 管理成员。

#### Scenario: 添加成员与改角色
- **WHEN** 组织 admin 将已注册用户添加为 editor
- **THEN** 成员列表出现该用户且角色为 editor

#### Scenario: 最后一个 admin 不可降级
- **WHEN** 组织 admin 尝试把自己或唯一 admin 降级为 viewer
- **THEN** 返回业务错误，角色保持不变

#### Scenario: 普通成员无权管理成员
- **WHEN** editor 或 viewer 调用成员管理接口
- **THEN** 返回 40301 无权限

#### Scenario: 用邀请码注册加入已有组织
- **WHEN** 新用户提交有效 viewer 邀请码注册
- **THEN** 直接成为该组织 viewer，不创建个人组织

### Requirement: 组织内角色权限
系统 SHALL 按组织内角色控制操作：viewer MUST 只能读取；editor MUST 能创建/编辑事故、提交诊断、人工复核、编辑拓扑与查询数据，但 MUST NOT 管理成员、修改连接器配置、回滚拓扑；admin MUST 拥有 editor 全部权限并可管理成员、组织、连接器配置/连接/断开与拓扑回滚。

#### Scenario: viewer 写操作被拒绝
- **WHEN** viewer 调用创建事故或提交诊断接口
- **THEN** 返回 40301 无权限

#### Scenario: editor 可做日常运维写操作
- **WHEN** editor 创建事故、提交诊断或保存拓扑草稿
- **THEN** 操作成功

#### Scenario: editor 不能修改连接器配置
- **WHEN** editor 调用连接器配置保存或连接接口
- **THEN** 返回 40301 无权限

### Requirement: 业务数据按组织隔离
系统 SHALL 将事故、连接器、拓扑版本归属到组织；事故列表、详情、报告、证据、通知、诊断 MUST 只返回或操作当前组织的数据；跨组织访问 MUST 返回 40401；连接器与拓扑 MUST 按组织独立维护并在新组织创建时自动初始化内置清单；告警 webhook MUST 归入默认组织；Agent 工具网关 MUST 按事故所属组织选择连接器配置；告警历史查询、同簇告警查询与告警漏斗 MUST 按查询或事故所属组织过滤，跨组织告警 MUST 不可见。

#### Scenario: 跨组织访问事故返回不存在
- **WHEN** 用户 B 访问用户 A 个人组织下的事故
- **THEN** 返回 40401，不泄露事故内容

#### Scenario: 新组织自动初始化连接器
- **WHEN** 用户创建新组织
- **THEN** 新组织拥有完整的 10 个内置连接器卡片且与默认组织配置互不影响

#### Scenario: 同组织成员共享数据
- **WHEN** 同一组织的两个成员查询事故列表
- **THEN** 两者看到相同的事故集合，且角色决定其可执行的操作

#### Scenario: 告警查询按组织隔离
- **WHEN** 组织 A 通过告警查询能力或事故告警漏斗查询告警，而组织 B 存在同期告警
- **THEN** 返回结果只包含组织 A 的告警，不包含组织 B 的告警

### Requirement: 基础资源限制
系统 SHALL 实施基础资源限制：同一用户名登录失败超过阈值时 MUST 暂时拒绝登录；每个用户的有效会话数 MUST 有上限；每个组织同时进行中的诊断任务数 MUST 有上限；每个组织每日 LLM 费用 MUST 有上限；超限 MUST 返回可读错误并拒绝请求。

#### Scenario: 并发诊断超限被拒绝
- **WHEN** 组织已有达到上限的进行中诊断任务时再次提交诊断
- **THEN** 返回业务错误，不创建新任务

#### Scenario: 每日预算超限被拒绝
- **WHEN** 组织当日诊断费用已达预算上限时提交诊断
- **THEN** 返回业务错误，不调用诊断引擎

### Requirement: 前端认证与角色界面
前端 SHALL 提供登录/注册页、当前用户与组织切换、成员管理页与路由守卫；未登录访问受保护页面 MUST 跳转登录页并在登录后回到原页面；请求 MUST 携带 `Authorization` 与 `X-Org-Id`；收到 40101 MUST 清除本地会话并跳转登录页；界面 MUST 按角色隐藏或禁用无权操作，非 admin MUST 看不到成员管理入口。

#### Scenario: 未登录访问事故列表
- **WHEN** 未登录用户打开 `/incidents`
- **THEN** 重定向到登录页，登录成功后回到事故列表

#### Scenario: 切换组织后数据刷新
- **WHEN** 用户在顶部切换当前组织
- **THEN** 后续请求携带新 `X-Org-Id`，页面重新加载该组织数据

#### Scenario: 角色控制按钮可见性
- **WHEN** viewer 打开事故详情页
- **THEN** 提交诊断、人工复核等写操作按钮被禁用或隐藏
