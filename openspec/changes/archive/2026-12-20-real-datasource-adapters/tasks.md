# Tasks

## 1. OpenSpec 与配置

- [x] 1.1 创建 `real-datasource-adapters` 变更（proposal/design/tasks/spec delta）并通过 `openspec validate --all --strict`
- [x] 1.2 `ProjectConfig` 增加日志 SSH 目标/远程根目录、连接器路由读取；`project.template.json` 更新服务器 IP 为 `118.31.108.178`，新增 `datasources.logs.sshTarget/remoteRoot` 与 `connectors.routes`

## 2. 后端基础设施

- [x] 2.1 新增 `SshCommandExecutor` / `OpenSshCommandExecutor`；重构 `SshDockerDeploymentDiscovery` 复用它；新增使用 `priority()` 的排序支持
- [x] 2.2 新增 `ConnectorRoutingService` 与 `ConnectorController` 路由接口；改造 `ConnectorService.query`：显式路由、auto 真实优先、真实失败不回退 Mock
- [x] 2.3 新增 `LogTraceConnectorAdapter`（`log-trace`）：样本解析、traces.json 查询、错误语义与 probe
- [x] 2.4 新增 `DockerServiceStateConnectorAdapter`（`docker-state`）：SSH docker inspect + Prometheus 窗口指标
- [x] 2.5 新增 `DockerDeployHistoryConnectorAdapter`（`docker-deploy`）：SSH docker inspect 部署事实
- [x] 2.6 新增 `SshLogConnectorAdapter`（`ssh-log`）：SSH 实时日志检索、时间窗过滤与命令转义
- [x] 2.7 更新 `BuiltinConnectors`（10 个内置连接器，真实类型/描述）；保留骨架适配器仅作无真实源或显式路由时的 Mock
- [x] 2.8 `AgentToolController` 接收 `X-Incident-Id`；`Query.QueryRequest` 增加 `incidentId` 并保留旧构造重载

## 3. Python Agent

- [x] 3.1 `ConsoleGateway` 支持 `incident_id` 并发送 `X-Incident-Id`；`diagnose_api` 注入 `req.incidentId`
- [x] 3.2 `get_trace` 参数补充可选 `start/end` 并透传；更新相关测试

## 4. 测试与验证

- [x] 4.1 Java 新增适配器/路由/SSH/控制器单元与集成测试，修正既有期望；`mvn test` 全通过
- [x] 4.2 Python `ruff check` + `pytest` 全通过
- [x] 4.3 本机控制台实测：SSH 真实查询调用链/服务状态/部署历史/实时日志；路由切换 `ssh-log` ↔ `logfile` 演示业务无感知
- [x] 4.4 更新 README 与 VERIFICATION.md；评估日志缺口边界；归档 change 并提交
