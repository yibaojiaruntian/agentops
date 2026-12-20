# Verification: real-datasource-adapters

日期：2026-12-20  
范围：真实数据源适配器（`ssh-log` / `log-trace` / `docker-state` / `docker-deploy`）、能力路由与切换、事故上下文透传、实时日志缺口处理。  
费用：**0 元**（未调用真实大模型；所有验证为本地测试、真实 SSH 只读查询与工具网关接口调用）。

## 1. 自动化测试

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| Java 全量测试 | `apps/console`: `mvn -q test` | **186 passed / 0 failed / 0 errors**（32 个测试类） |
| Python 静态检查与测试 | `apps/agent`: `uv run ruff check .` + `uv run pytest -q` | **All checks passed / 93 passed** |
| 前端类型检查、测试、构建 | `apps/frontend`: `npm run typecheck` + `npm run test` + `npm run build` | **typecheck 通过 / 14 文件 106 测试通过 / build 通过** |
| OpenSpec 校验 | `openspec validate --all --strict` | **15 passed / 0 failed** |

新增/重点覆盖：
- Java：`LogTraceConnectorAdapterTest`（4）、`DockerDeployHistoryConnectorAdapterTest`（3）、`SshLogConnectorAdapterTest`（5，含时间窗、截断保留最新、命令转义、失败与 probe）、`DockerServiceStateConnectorAdapterTest`（3）、`ConnectorRoutingServiceTest`（5）、`AgentToolAndInternalControllerTest` 事故头解析；既有集成测试修正后全部通过。
- Python：`get_trace` 透传 `start/end`、`ConsoleGateway` 仅在有事故 ID 时发送 `X-Incident-Id`、`_run_task` 将 `req.incidentId` 注入网关。

测试隔离：`application-test.yml` 指向测试配置 `src/test/resources/test-config/project.template.json`，样本根目录为不存在的 `src/test/resources/no-samples`，SSH 目标为 `root@invalid`，不读取本机 `user.project.json` 与真实服务器。

## 2. 配置与服务器地址

- 服务器新地址 `118.31.108.178` 已写入 `config/project.template.json`（`topology.discovery.sshTarget`、`datasources.logs.sshTarget`、`datasources.docker.sshTarget`）。
- `config/user.project.json` 顶层键为 `datasources,mysql,notify`，其中 `datasources.logs` 仅覆盖 `rootDir`，`datasources.prometheus.baseUrl=http://127.0.0.1:19090`；`connectors` 缺省。由于配置采用递归深合并，模板中的 `logs.sshTarget/remoteRoot` 与 `connectors.routes` 默认值在运行时保留。
- 服务器只读实测可用：`docker inspect`、`docker stats`、Prometheus HTTP API、`/opt/cascade-fault-lab/logs/<service>/app.log`。
- 隧道脚本 `ops-monitoring/tunnel.ps1` 与 `ops-monitoring/prometheus.yml` 注释已更新为新 IP；本次实测直接启动 SSH 端口转发 `19090 -> 服务器 9090`，`/-/ready` 返回 `Prometheus Server is Ready.`。

## 3. 真实接口实测（新 jar，8088）

启动：`AGENTOPS_CONFIG=D:/graduation thesis/agentops/config/user.project.json`，`java -jar target/agentops-console-0.1.0.jar`（独立进程）。`/api/health` 返回 `UP`、`dbConfigured=true`。

### 3.1 路由清单

`GET /api/connectors/routes`：
- `metrics.query=prometheus`，可选 `prometheus`
- `logs.search=ssh-log`，可选 `ssh-log, logfile`
- `trace.query=log-trace`，可选 `log-trace, trace`
- `service.state=docker-state`，可选 `docker-state, service-state`
- `deploy.history=docker-deploy`，可选 `docker-deploy, deploy-history`

### 3.2 服务状态（真实 SSH + Prometheus）

`POST /api/agent/tools/get_service_state`，`{service:"gateway-service"}`：
- `source=docker-state`、`mock=false`
- `status=running`、`restartCount=0`、`cpuPercent=0.1`、`memoryMb=103.2`

### 3.3 部署历史（真实 SSH docker inspect）

`POST /api/agent/tools/get_deploy_history`，`{service:"order-service"}`：
- `source=docker-deploy`、`mock=false`
- 条目 1：镜像 `cascade-fault-lab-order-service`，`changedAt=2026-12-20 15:40:53`，摘要「容器启动…」
- 条目 2：镜像 `cascade-fault-lab-order-service`，`changedAt=2026-12-14 19:35:08`，摘要「容器创建…来源 docker inspect」

### 3.4 调用链（事故上下文）

`POST /api/agent/tools/get_trace`，请求头 `X-Incident-Id: 9004`，`{service:"order-service", limit:3}`：
- `source=log-trace`、`mock=false`、`matchCount=576`、`truncated=true`
- 返回 3 条，耗时降序：`297b3caff7f890bc` 652ms / `d057f975f5956ee3` 564ms / `305e280da663c995` 562ms，均为 7 span、`hasError=false`
- 非法事故头 `X-Incident-Id: abc` 返回 HTTP 400、`code=40001`、消息 `非法事故标识: X-Incident-Id=abc`

### 3.5 实时日志（默认 ssh-log）

`POST /api/agent/tools/query_logs`，`{service:"gateway-service", limit:3}`：
- `source=ssh-log`、`mock=false`、`matchCount=22`、`truncated=true`
- 返回窗口内最新 3 条，时间戳 `2026-12-20T15:43:26.847` ~ `2026-12-20T15:43:37.959`，与服务器 `tail -n 1 app.log` 一致
- 说明：修复了初版截断保留最早 3 条的问题，改为按时间顺序保留最新 `limit` 条；新增单测覆盖。
- 期间出现 1 次 SSH 命令 15 秒超时，接口按约定返回可读错误（`远程日志查询失败: SSH 命令超时（15 秒）`，`mock=false`）且未回退本地日志；随后直接 SSH 实测 719ms 成功，重试接口成功，判定为当时瞬时网络/服务器抖动。

### 3.6 指标查询（Prometheus 隧道）

`POST /api/agent/tools/query_metrics`，`{service:"gateway-service", metric:"process_cpu_usage", limit:3}`：
- `source=prometheus`、`mock=false`
- 返回 1 条序列，标签 `application=gateway-service`，数据点值约 `0.0061038`

## 4. 适配器切换演示（业务无感知）

脚本：`scripts/demo-adapter-switch.ps1`（PowerShell 5.1，ASCII 输出）。实测结果：
- 默认 `ssh-log`：`source=ssh-log`、`mock=false`、返回 3 条 / 命中 22 条、时间 `2026-12-20T15:43:26.847` ~ `15:43:37.959`
- `PUT /api/connectors/routes` 切换为 `logfile`：同一请求返回 `source=logfile`、`mock=false`、返回 3 条 / 命中 3647 条、时间 `2026-12-15T10:48:02.839` ~ `10:48:03.263`
- `finally` 恢复 `ssh-log` 后再次查询：回到 `source=ssh-log`、命中 22 条、时间与默认一致
- 切换前后返回字段结构一致（`source/mock/logs/matchCount/truncated`），调用方请求体与解析逻辑未变化；显式路由失败不会静默回退 Mock（由单测与上述超时实测共同验证）。

## 5. 已知边界与未验证项

- **调用链仍是样本级**：`log-trace` 读事故取证样本 `traces.json`，实时事故未采集样本时返回「未找到事故取证样本」，不借用其他事故样本；不是在线分布式追踪系统。
- **远程日志能力边界**：只读 SSH、无集中索引；无关键字时最多读 `app.log` 尾部 2000 行，有关键字时 `grep` 后最多 3000 行；15 秒超时；依赖 SSH 可达与服务器日志轮转策略。
- **路由切换为内存覆盖**：控制台重启后回到 `config/project.template.json` 的 `connectors.routes` 默认值；未提供前端路由切换 UI（通过接口与演示脚本操作）。
- **未做真实 LLM 端到端诊断**：遵守本轮不花费模型费用的约束；Python 诊断循环接到工具网关、事故头透传由单元测试覆盖，真实 SSE/报告链路未在本轮重新跑模型。
- 旧服务器 IP 仅保留在历史归档文档中，作为历史记录不改写。
