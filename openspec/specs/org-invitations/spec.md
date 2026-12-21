# org-invitations Specification

## Purpose
TBD - created by archiving change org-invitations-onboarding. Update Purpose after archive.

## Requirements

### Requirement: 组织邀请管理
系统 SHALL 允许组织 admin 生成、列出与撤销邀请；邀请 MUST 绑定组织、目标角色（admin/editor/viewer，默认 viewer）、有效期与最大使用次数；邀请码 MUST 由安全随机数生成，数据库 MUST 只保存其 SHA-256 哈希；邀请码明文 MUST 只在创建响应中返回一次；非 admin MUST NOT 生成、查看或撤销邀请。

#### Scenario: admin 生成邀请
- **WHEN** 组织 admin 提交生成邀请请求（角色 viewer，有效期 7 天）
- **THEN** 返回包含明文邀请码与过期时间的邀请记录，列表中不再出现明文

#### Scenario: 非 admin 不能管理邀请
- **WHEN** editor 或 viewer 调用生成/列出/撤销邀请接口
- **THEN** 返回 40301 无权限

#### Scenario: 撤销邀请后失效
- **WHEN** admin 撤销某邀请后，用户使用该邀请码预览或接受
- **THEN** 返回邀请无效或已撤销，不加入组织

### Requirement: 邀请预览
系统 SHALL 提供公开的邀请预览接口，仅返回组织名、目标角色、过期时间与是否有效；MUST NOT 泄露组织成员、事故或其他内部数据。

#### Scenario: 预览有效邀请
- **WHEN** 用户（无论是否登录）访问有效邀请码的预览接口
- **THEN** 返回组织名、角色与有效期，不包含成员列表

#### Scenario: 预览过期或撤销的邀请
- **WHEN** 访问已过期或已撤销的邀请码
- **THEN** 返回 40401 或 valid=false 的可读错误，不泄露组织信息

### Requirement: 使用邀请加入组织
系统 SHALL 允许已登录用户通过邀请码加入组织；加入 MUST 以邀请记录的角色为准；已是成员时 MUST 幂等返回；加入成功后 MUST 把当前会话的当前组织切换到目标组织；邀请过期、撤销或使用次数耗尽时 MUST 拒绝加入且不修改成员关系。

#### Scenario: 已登录用户接受邀请
- **WHEN** 已登录用户对有效邀请码调用接受接口
- **THEN** 成为该组织成员且角色为邀请指定角色，当前会话组织切换为目标组织

#### Scenario: 已是成员时重复接受
- **WHEN** 已是组织成员的用户再次接受同一邀请
- **THEN** 返回 alreadyMember=true，不重复插入成员，不改变已有角色

#### Scenario: 未登录不能接受邀请
- **WHEN** 未携带 token 调用接受邀请接口
- **THEN** 返回 40101 未认证

### Requirement: 注册时通过邀请码加入已有组织
系统 SHALL 在注册请求中支持可选邀请码；携带有效邀请码时 MUST 不再创建个人组织，而是以邀请角色加入目标组织并把当前组织设为该组织；邀请无效时 MUST 拒绝注册且不创建用户；未携带邀请码时 MUST 创建用户自己的组织（名称可取注册请求中的组织名，默认「{username} 的组织」）并成为 admin，且 MUST 初始化内置连接器与拓扑种子。

#### Scenario: 新用户用邀请码注册为 viewer
- **WHEN** 新用户提交合法用户名、密码与有效 viewer 邀请码
- **THEN** 创建用户并成为目标组织 viewer，不创建个人组织，返回的 currentOrg 为目标组织

#### Scenario: 无效邀请码注册被拒绝
- **WHEN** 新用户提交不存在或已过期的邀请码
- **THEN** 返回可读错误，用户未被创建

#### Scenario: 不带邀请码注册创建组织并初始化
- **WHEN** 非首个用户不带邀请码注册并填写组织名
- **THEN** 创建该组织、用户为 admin，组织拥有内置连接器与拓扑种子

### Requirement: 新组织拓扑懒初始化可用
系统 SHALL 在新组织尚无拓扑版本时于首次读取时生成种子版本，且该懒初始化 MUST 在可写事务中完成，不得因只读事务返回 500。

#### Scenario: 新组织打开拓扑页
- **WHEN** 新注册用户访问自己组织的拓扑当前版本接口
- **THEN** 返回 200 与种子版本，不返回 500
