# Design

## Context

- 当前工具链路：Python 5 个工具 → Java `POST /api/agent/tools/{tool}` → `ConnectorService.query(capability, request)` → `ConnectorRegistry` 按能力查找适配器。指标走 `PrometheusConnectorAdapter`，日志走 `LogFileConnectorAdapter`，调用链/服务状态/部署历史走 `SkeletonConnectorAdapter`（`mock=true`）。
- 服务器 `118.31.108.178`（2 核 4G）以 Docker Compose 运行 6 个业务容器与 mysql/prometheus/rabbitmq/redis；控制面本机已具备 OpenSSH 免密只读执行 `docker ps` 的条件。实测 `docker inspect` 可读取容器 State/RestartCount/OOMKilled/StartedAt/Config.Image/Created，Prometheus 的 `up`、`process_cpu_usage`、`jvm_memory_used_bytes` 带 `service` 标签，服务器日志目录为 `/opt/cascade-fault-lab/logs/<service>/`。
- 样本目录（`server-data-live/incident_*` 或 `exp_*`）已有由 `trace_rebuild.py` 从日志重建的 `traces.json`，含 `traceId/spanId/parentSpanId/service/spanName/durationMs/errorType/timestamp`；`SampleResolver` 能按事故时间定位样本目录。
- 控制实验变量与数据面约束：不向服务器新增常驻组件，不部署 ELK/Loki/Jaeger/Langfuse/Jenkins。

## Goals / Non-Goals

**Goals:**
- `get_trace`、`get_service_state`、`get_deploy_history` 返回 `mock=false` 的真实数据；无数据或不可达时返回可读错误，不伪造。
- 实时事故的 `query_logs` 能读取服务器当前日志，减少“拷贝样本已过期”的缺口；本地日志继续服务离线回放。
- 数据源可切换：新增/替换适配器只改配置或路由，不改 Agent 工具与业务调用方；提供运行时接口做演示。
- 保留扩展口：未来接入 OTel/Loki/ELK/Jenkins 时只需新增适配器类型并切换路由。

**Non-Goals:**
- 不引入 ELK/Loki、OpenTelemetry Collector、Langfuse、Jenkins 或服务网格。
- 不实现完整历史部署流水线入库（本轮用容器运行时事实 + 拓扑同步；后续可加 `deploy_record`）。
- 不做对话式 Chat、不补认证/RBAC、不迁移 Agent 框架。
- 不修改实验日志/标签隔离与评测口径；本轮不调用真实 LLM。

## Decisions

### 适配器类型与能力

| 能力 | 适配器类型 | 数据源 | 说明 |
|---|---|---|---|
| `logs.search` | `ssh-log` | 服务器日志（SSH 只读） | 实时检索，默认数据源 |
| `logs.search` | `logfile` | 本地日志/样本目录 | 离线回放、评测和历史样本 |
| `metrics.query` | `prometheus` | Prometheus HTTP API | 保持现有 |
| `trace.query` | `log-trace` | 样本 `traces.json` | 日志重建调用链 |
| `service.state` | `docker-state` | SSH `docker inspect` + Prometheus 窗口指标 | 容器事实 + 窗口状态 |
| `deploy.history` | `docker-deploy` | SSH `docker inspect` | 容器创建/启动/镜像/重启事实 |
| 任意 | `SkeletonConnectorAdapter` | Mock 占位 | 仅当能力无真实适配器或显式路由到 Mock 时使用 |

`ConnectorAdapter` 契约保持 `type/provider/category/displayName/description/capabilities/mock/probe/execute`；新增默认方法 `priority()` 仅用于 `auto` 路由下的真实适配器顺序（默认 100，骨架 900）。`Query.QueryResult` 的 `source` 即适配器类型，调用方可据此判断来源。

### 数据源路由

- 配置：`connectors.routes.<capability>` 指定适配器类型或 `auto`；模板默认值：
  - `logs.search=ssh-log`、`trace.query=log-trace`、`service.state=docker-state`、`deploy.history=docker-deploy`、`metrics.query=prometheus`。
- 新增 `ConnectorRoutingService`：启动时读取配置，保存内存覆盖值用于演示；提供 `GET/PUT /api/connectors/routes`（PUT body 为 `{ "<capability>": "<adapterType|auto>" }`，校验能力已知且适配器支持该能力）。
- `ConnectorService.query` 解析路由：
  - 显式路由：只调用指定适配器；适配器不存在/不支持/执行失败时直接返回失败（`error != null`），不换源、不回退 Mock。
  - `auto`：对真实适配器按 `priority()` 排序尝试，全部失败时返回最后一个真实错误；仅当能力下没有任何真实适配器时才使用 Mock。
- 这样「换源」仅改变路由值，工具名、入参、返回信封与前端/Agent 代码均不变；演示时把 `logs.search` 在 `ssh-log` 与 `logfile` 间切换即可观察 `source` 变化而业务结果结构一致。

### 共享 SSH 执行器

- `SshCommandExecutor` 接口：`String execute(String target, String remoteCommand)`；`OpenSshCommandExecutor` 实现固定只读命令，使用本机 OpenSSH（Windows 回退 `C:/Windows/System32/OpenSSH/ssh.exe`），参数 `-o BatchMode=yes -o ConnectTimeout=6 -o LogLevel=ERROR`，命令超时 15 秒，输出写临时文件避免管道阻塞，非 0 退出抛可读错误。
- 目标解析：`topology.discovery.sshTarget` 与 `datasources.logs.sshTarget`（空时回退前者）；提供 `logsRemoteRoot` 默认 `/opt/cascade-fault-lab/logs`。
- 安全约束：服务名/容器名必须匹配 `[A-Za-z0-9][A-Za-z0-9_.-]*`；关键字去掉换行并做单引号 shell 转义；命令模板固定，不把模型参数直接拼进 shell 之外的任何执行入口。

### 真实调用链适配器（log-trace）

- 解析 `traces.json`（对象或数组形式），对每条 trace 聚合 `traceId/server/spanCount/durationMs/hasError`；按 `traceId` 精确匹配或按服务（任一层级 span 或顶层 services）过滤，按耗时降序，默认上限 50，超出置 `truncated=true`，`matchCount` 记录命中总数。
- 样本定位优先级：请求 `incidentId` → `IncidentMapper.selectById` + `SampleResolver.resolve(incident)`；否则请求 `start` → `SampleResolver.resolve(start)`；否则取最新样本目录。事故 ID 存在但找不到匹配样本时直接返回原因，不回退到其他样本，避免拿错样本。
- 无样本目录、缺 `traces.json` 或解析失败均返回 `QueryResult.failure`（`mock=false`）；`probe` 检查样本根目录存在且至少一个样本含 `traces.json`。

### 真实服务状态适配器（docker-state）

- 必填服务名，先做名称正则校验；SSH 执行 `docker inspect <service>` 解析 JSON 数组首项：`State.Status`、`RestartCount`、`State.OOMKilled`、`State.StartedAt`。
- Prometheus 查询同窗口的 `up`、`process_cpu_usage`、`jvm_memory_used_bytes`（通过 `PrometheusConnectorAdapter` 复用现有查询，不新增指标通道）：`cpuPercent = 最后一点 * 100`，`memoryMb = 各序列最后一点之和 / 1048576`；`up` 最后一点为 0 时状态记为 `down`，否则使用容器状态；`OOMKilled=true` 时状态记为 `oom_killed`。
- 语义区分：Prometheus 值来自事故窗口（真实现场），`docker inspect` 是当前容器事实（重启次数、启动时间、OOM 标记在故障恢复后仍保留）；无窗口时用即时查询。SSH 不可达返回失败错误，不用 Mock 掩盖；Prometheus 无数据时 CPU/内存字段为空而不是编造。
- `probe` 通过 SSH 执行 `docker ps -q` 判断可达。

### 真实部署历史适配器（docker-deploy）

- 必填服务名并做正则校验；SSH `docker inspect <service>` 解析 `Created`、`State.StartedAt`、`Config.Image`、`Image`、`RestartCount`、`State.OOMKilled`。
- 返回至多两条真实条目：容器创建（`changedAt=Created`）与容器启动（`changedAt=StartedAt`，当与创建时间不同或重启次数>0 时）；`version` 取镜像 tag，缺失取镜像 ID 前 12 位；`summary` 写明镜像、重启次数、OOM 状态与来源；时间统一转换为本机时区字符串；按时间倒序。
- 不加入虚构的 Jenkins 构建记录；未来接入 CI/CD 时新增适配器实现同一能力并通过路由切换。

### 实时远程日志适配器（ssh-log）与日志缺口

- 现状缺口核实：`capture_window.sh` 采集产物只有 `metrics.csv/traces.json/docker_stats.csv/experiment.log`，原始日志留在服务器；`query_logs` 读本地 `datasources.logs.rootDir`，对实时事故会读到旧目录或无匹配数据——用户判断基本正确（案发现场日志不是最新）。
- 本轮补法：新增 `SshLogConnectorAdapter`，诊断时通过只读 SSH 直接读取 `/opt/cascade-fault-lab/logs/<service>/`：
  - 有关键字：`grep -h -F -e '<kw>' -- <dir>/*.log 2>/dev/null | tail -n 3000`；
  - 无关键字：`tail -n 2000 <dir>/app.log 2>/dev/null`；
  - 输出在 Java 侧按事故时间窗（`parseTimestamp/inWindow`）过滤，转成 `LogHit`，默认上限由 `limit` 控制，`matchCount/truncated` 如实标注；无 SSH 目标或命令失败返回可读错误。
- 权衡：SSH 按需拉取不需要服务器常驻组件，能在诊断时刻读取最新日志；但它仍受 SSH 可达性、日志轮转/行数上限与无集中索引限制，不是长期可靠日志服务。生产化时新增 Loki/ELK 适配器并切换路由即可，Agent 工具与业务无感知；论文中把这条边界写清楚。
- 样本回放/评测继续使用 `logfile` 适配器；模板默认路由为 `ssh-log`，测试与离线场景可显式切换 `logfile`。

### 事故上下文透传与前端/网关

- `Query.QueryRequest` 增加第 8 个字段 `Long incidentId`，保留旧构造重载；`AgentToolController` 从请求头 `X-Incident-Id` 解析并传入（非法数字返回 40001）。
- Python `ConsoleGateway` 增加可选 `incident_id`，`call()` 时带 `X-Incident-Id`；`diagnose_api._ensure_gateway(cfg, incidentId)` 在任务执行时注入 `req.incidentId`；`get_trace` 参数增加可选 `start/end`。
- 连接器页面沿用现有卡片；内置清单更新 10 个连接器（新增远程日志检索，调用链/服务状态/部署历史改为真实适配器）；路由演示接口不强制前端页面，提供 README/PowerShell 演示步骤。
