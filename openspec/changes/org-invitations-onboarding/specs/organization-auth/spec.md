# organization-auth Specification

## MODIFIED Requirements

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
