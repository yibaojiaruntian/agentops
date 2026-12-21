# connector-registry Specification

## ADDED Requirements

### Requirement: 连接器配置表单元数据
系统 SHALL 在连接器视图中返回每个内置适配器支持的配置字段元数据 `configSchema`，每个字段 MUST 包含键名、标签、输入类型、是否必填、是否密钥与可选的占位/帮助文本。密钥字段 MUST 由统一敏感键规则判断并标记为 `secret=true` 与密码输入类型；元数据 MUST NOT 包含任何配置值或密钥值。没有结构化配置字段的适配器 MUST 返回空字段列表。

#### Scenario: 内置适配器返回结构化字段
- **WHEN** 客户端读取 Prometheus、SSH 日志、日志文件或 Docker 适配器的连接器视图
- **THEN** 返回对应字段列表（如 `baseUrl`、`sshTarget`、`rootDir`），必填与密钥标记正确

#### Scenario: 密钥字段不回传配置值
- **WHEN** 连接器配置中包含密钥值并读取连接器视图
- **THEN** `configSchema` 中仅包含字段元数据，不包含该密钥值

### Requirement: 数据源路由切换界面
系统 SHALL 在前端连接器页提供当前组织各能力路由的查看与切换入口，展示能力、当前路由与可选适配器；有权限的管理员切换后 MUST 调用当前组织路由接口并持久化，非管理员 MUST 只能查看。切换结果 MUST 展示成功或可读失败信息，加载失败时提供重试。

#### Scenario: 管理员切换日志路由
- **WHEN** 管理员在连接器页把 `logs.search` 从 `ssh-log` 切换为 `logfile`
- **THEN** 界面提交 `PUT /api/connectors/routes` 并显示切换成功，当前选项变为 `logfile`

#### Scenario: 非管理员只读
- **WHEN** 非管理员打开连接器页
- **THEN** 可以看到当前路由，但切换控件不可用
