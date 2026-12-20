# Proposal

## Why

事故诊断的五个工具里，调用链（`get_trace`）、服务状态（`get_service_state`）、部署历史（`get_deploy_history`）仍由骨架适配器返回 `mock=true` 占位；日志工具读的是本地历史日志目录，实时事故的日志无法反映服务器当前现场，只能依赖先前拷贝的样本或轮转文件。这导致两条链路的真实性缺口：

1. Agent 在真实告警触发的事故中拿不到调用链、容器状态与部署变更证据，只能凭指标推断；
2. 现场日志若不是最新的，工具取证与「案发现场」脱节，不能称为实时运维诊断。

同时，连接器层虽然已有 `ConnectorAdapter` 契约，但缺少可演示、可配置的数据源路由：换源只能改代码，且真实适配器失败时会静默回退到 Mock，违背「未获取不伪造」的原则。

## What Changes

- **共享只读 SSH 执行器**：抽取 `SshCommandExecutor` / `OpenSshCommandExecutor`，复用本机 OpenSSH 执行固定只读命令（`BatchMode=yes`、连接超时、15 秒命令超时、临时文件接收输出），重构部署发现使用它；不向服务器新增任何常驻组件。
- **真实调用链适配器**（`log-trace`）：读取事故样本目录中的真实 `traces.json`（由服务日志重建），支持按 `traceId` 精确查询、按服务过滤并按耗时排序；事故上下文通过请求头 `X-Incident-Id` 传入，适配器用 `SampleResolver` 定位样本；无样本时返回可读错误而不是 Mock。
- **真实服务状态适配器**（`docker-state`）：通过只读 SSH 执行 `docker inspect <service>` 获取容器状态、重启次数、OOM 标记、启动时间，并结合 Prometheus 的 `up` / `process_cpu_usage` / `jvm_memory_used_bytes` 时间窗指标；区分窗口指标与当前容器事实，返回 `mock=false`。
- **真实部署历史适配器**（`docker-deploy`）：通过只读 SSH 执行 `docker inspect <service>` 读取容器创建时间、启动时间、镜像与重启次数，返回真实部署条目；无 Jenkins 流水线时不伪造构建历史。
- **实时远程日志适配器**（`ssh-log`）：诊断时通过只读 SSH 直接检索服务器日志目录（按服务、关键字、时间窗过滤，限制返回行数），不再依赖本地拷贝；本地 `logfile` 适配器保留用于离线回放与样本评测。
- **数据源路由与可切换演示**：新增配置 `connectors.routes` 与运行时接口 `GET/PUT /api/connectors/routes`；调用方只依赖能力，不感知具体适配器；显式路由失败返回错误，不静默换源或降级到 Mock；仅当某能力不存在真实适配器时才能使用 Mock 占位。
- **事故上下文透传**：Java `Query.QueryRequest` 增加 `incidentId`；工具网关接收 `X-Incident-Id` 请求头；Python `ConsoleGateway` 在诊断任务中透传事故 ID；`get_trace` 工具参数补充可选 `start` / `end`。
- **配置与文档**：模板配置更新服务器 SSH 目标为 `root@118.31.108.178`，新增日志远程配置与路由默认值；更新内置连接器清单与 README 的数据源/日志缺口说明。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `connector-registry`：新增数据源路由与运行时切换、真实适配器优先与失败不静默回退 Mock 的契约。
- `datasource-query`：调用链、服务状态、部署历史切换为真实数据源；新增 SSH 实时日志检索与事故上下文透传。
- `agent-tool-loop`：工具网关透传事故 ID；真实数据源可用时不再以 Mock 占位；无真实源时才保留 Mock 标注。

## Impact

- 后端：新增 SSH 执行器、真实适配器、路由服务与接口；修改 `Query`、`ConnectorService`、`AgentToolController`、`BuiltinConnectors`、`ProjectConfig`、`SshDockerDeploymentDiscovery`；测试配置隔离样本目录。
- Python：`ConsoleGateway` 增加事故上下文请求头；`diagnose_api` 注入事故 ID；`get_trace` 参数补充；相应单测更新。
- 配置与文档：`config/project.template.json`、README、验证记录；服务器 IP 更新为 `118.31.108.178`。
- 费用：本轮不调用真实大模型，费用 0 元；验证使用本地测试与服务器只读命令。
