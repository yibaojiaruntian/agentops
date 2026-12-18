# project-foundation Specification

## Purpose
定义 AgentOps 工程底座的行为契约：仓库布局、配置边界、质量门禁与三端服务的启动方式，使后续每个里程碑都在同一套可验证的骨架与约定上增量开发。

## Requirements

### Requirement: 三端仓库布局
系统 SHALL 在仓库根目录提供三个可独立构建的应用目录：Java 控制台后端 `apps/console`、Python 诊断引擎 `apps/agent`、Vue3 前端 `apps/frontend`，以及共享配置目录 `config` 与基础设施目录 `infra`。

#### Scenario: 目录骨架存在
- **WHEN** 检查仓库根目录
- **THEN** 存在 `apps/console`、`apps/agent`、`apps/frontend`、`config`、`infra` 与 `openspec` 目录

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

### Requirement: 三端统一响应体与错误码
Java 控制台与 Python 诊断引擎的 HTTP 接口 SHALL 使用统一响应体 `{code, message, data}`；错误响应 MUST 包含可分类的错误码（`AUTH_*`、`BUSINESS_*`、`VALIDATION_*`、`SYSTEM_*`）与对应 HTTP 状态码。

#### Scenario: 成功响应
- **WHEN** 调用 `GET /api/health`
- **THEN** 响应为 `{code: 0, message: "ok", data: {...}}`

#### Scenario: 未知路径错误
- **WHEN** 调用不存在的路径
- **THEN** 响应为错误响应体且 `code` 以 `SYSTEM_` 或 `VALIDATION_` 开头，HTTP 状态为 4xx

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

### Requirement: 质量门禁
仓库 SHALL 提供可重复执行的质量门禁：`openspec validate --all`、`git diff --check`、Java 测试、Python 测试与静态检查、前端类型检查/测试/构建，全部通过方可归档 change。

#### Scenario: 门禁命令可执行
- **WHEN** 在干净检出上依次执行门禁命令
- **THEN** 所有命令以 0 退出码结束
