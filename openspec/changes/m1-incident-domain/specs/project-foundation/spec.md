# Spec Delta

## MODIFIED Requirements

### Requirement: 安全配置边界
系统 SHALL 只提交不含任何密钥的配置模板 `config/project.template.json`；本机配置 `config/user.project.json` MUST 被 git 忽略且由三端在运行时读取，任何密码、token 或密钥 MUST NOT 出现在仓库文件与日志中。

#### Scenario: 模板不含密钥
- **WHEN** 检查 `config/project.template.json`
- **THEN** 所有密码、密钥字段为空字符串或占位符

#### Scenario: 本机配置被忽略
- **WHEN** 执行 `git check-ignore config/user.project.json`
- **THEN** 命令返回被忽略

#### Scenario: 数据库凭据来自本机配置
- **WHEN** Java 控制台建立数据源连接
- **THEN** 数据库主机、端口、库名、用户名与密码全部来自本机配置或模板的合并结果，凭据不出现在仓库文件与启动日志中

### Requirement: 三端健康检查互通
系统 SHALL 提供健康检查链路：前端通过 Vite 代理访问 Java `GET /api/health`；Java 的 `/api/health` 响应 MUST 包含 Python 引擎 `GET /health` 的可达性结果与数据库连通性结果；Python `/health` 在进程存活时 MUST 返回 200。

#### Scenario: 引擎存活时健康检查通过
- **WHEN** Python 引擎在运行且调用 Java `GET /api/health`
- **THEN** 返回 200 且 data 中 `agentReachable` 为 true

#### Scenario: 引擎不可达时健康检查降级
- **WHEN** Python 引擎未运行且调用 Java `GET /api/health`
- **THEN** Java 仍返回 200 且 data 中 `agentReachable` 为 false（不抛出未处理异常）

#### Scenario: 数据库不可达时健康检查降级
- **WHEN** 数据库不可连接且调用 Java `GET /api/health`
- **THEN** Java 仍返回 200 且 data 中 `dbConfigured` 为 false（不抛出未处理异常）

#### Scenario: 数据库可达时健康检查通过
- **WHEN** 数据库可连接且调用 Java `GET /api/health`
- **THEN** 返回 200 且 data 中 `dbConfigured` 为 true
