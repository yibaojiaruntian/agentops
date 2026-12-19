# AgentOps 智能运维诊断系统

毕业设计《基于大语言模型的智能运维诊断系统设计与实现》的新工程仓库。采用 OpenSpec（spec-driven，简体中文）做规范驱动开发。

## 目录

| 路径 | 说明 |
| --- | --- |
| `apps/console` | Java 控制台后端（Spring Boot 3.3.5 + Java 17 + Maven + MyBatis，端口 8088，包 `com.ecut.agentops`） |
| `apps/agent` | Python 诊断引擎（FastAPI + Pydantic v2，uv 管理，端口 8000，包 `agentops_agent`） |
| `apps/frontend` | Vue3 前端工作台（Vue 3.5 + Vite 7 + Pinia + Vue Router 4 + Element Plus 暗色主题，端口 5173） |
| `config` | 配置模板 `project.template.json`（入库，无密钥）与本机配置 `user.project.json`（git 忽略，含密码） |
| `infra` | 基础设施说明与数据库初始化脚本（`infra/db/init.sql`，MySQL 8 用本机服务，不走 Docker） |
| `infra/db/seed` | 真实历史诊断产物种子（生成脚本 + 幂等导入脚本 + 产物 JSON），详见下文「种子数据」 |
| `apps/console/src/main/resources/mapper/` | MyBatis Mapper XML（`Incident` / `Alert` / `DiagnosisTask` / `User` / `Connector` / `DiagnosisReport` / `DiagnosisStep` / `Evidence`） |
| `openspec` | OpenSpec 规格与 change（`openspec/changes/`） |

## 本机前置

- JDK 17：`C:/Program Files/Java/jdk-17`
- Maven：`D:/maven/apache-maven-3.9.10/bin/mvn.cmd`
- Python 3.13 + uv：`C:/Users/况一炜/.local/bin/uv.exe`
- Node 22：`D:/node_js/node.exe`（npm 在 `D:/node_js/npm.cmd`）
- 本机 MySQL 8：`127.0.0.1:3306`，服务 `MySQL80`



## 技术栈（后端）

| 层 | 选型 |
| --- | --- |
| 框架 | Spring Boot 3.3.5 / Java 17 / Maven |
| 持久层 | **MyBatis**（`mybatis-spring-boot-starter` 3.0.3）：Mapper 接口 + XML 映射（`apps/console/src/main/resources/mapper/`） |
| 数据源 | HikariCP + MySQL Connector/J 8，凭据由 `ProjectConfig` 注入，不写入 `application.yml` |
| 事务 | Spring `@Transactional`（MyBatis-Spring 事务管理器） |
| POJO | `com.ecut.agentops.model`，不含持久层注解；枚举按名称字符串存取 |
| 错误处理 | `@RestControllerAdvice` 统一转 `{code, message, data}` |

## 数据库初始化（M1 起必需）

本机 MySQL 8（库名 `agentops`）的建库建表脚本位于 `infra/db/init.sql`（幂等，可重复执行）：

```powershell
$cfg = Get-Content 'D:/graduation thesis/agentops/config/user.project.json' -Raw | ConvertFrom-Json
$env:MYSQL_PWD = $cfg.mysql.password
$sql = 'D:/graduation thesis/agentops/infra/db/init.sql' -replace '\\', '/'
& 'D:/MySQL/MySQL Server 8.0/bin/mysql.exe' --default-character-set=utf8mb4 -h 127.0.0.1 -P 3306 -u $cfg.mysql.username agentops --execute="source $sql"
```

> **不要用 `Get-Content ... | mysql` 导入 SQL。** Windows PowerShell 5.1 的 `$OutputEncoding` 默认是 ASCII，管道传给原生程序时所有非 ASCII 字符会被替换成 `?`，中文会静默变成问号（曾经真实发生过）。一律用 mysql 客户端的 `source` 指令直接读文件；`source` 的路径必须用**正斜杠**，反斜杠会被客户端当转义符。

建表：`user` / `incident` / `alert` / `diagnosis_task` / `connector` / `evidence` / `diagnosis_report` / `diagnosis_step`。MyBatis 侧不自动建表，Mapper XML 与表结构的偏差会在集成测试中直接暴露（测试用 H2 schema：`apps/console/src/test/resources/schema-h2.sql`）。

## 配置

1. 复制 `config/project.template.json` 为 `config/user.project.json`（已被 `.gitignore` 忽略）。
2. 在 `config/user.project.json` 的 `mysql.password` 填入本机 MySQL 8 的 root 密码（M1 建表前必须）。
3. 三端运行时深合并「模板 + 本机配置」（`mysql.password` 必须填真实密码，`/api/health` 的 `dbConfigured` 为 true 才表示数据库真的连得上）：
   - Java：`--agentops.config=<user.project.json 或 config 目录>` 或环境变量 `AGENTOPS_CONFIG`
   - Python：环境变量 `AGENTOPS_CONFIG`（指向 user.project.json 或 config 目录）
   - 前端：只经 Vite 代理访问 `/api`，不读取含密钥的配置

## 启动（三端）

### Python 诊断引擎（8000）

```powershell
Set-Location 'D:/graduation thesis/agentops/apps/agent'
$env:AGENTOPS_CONFIG='D:/graduation thesis/agentops/config/user.project.json'
uv run uvicorn agentops_agent.main:app --port 8000
```

验证：`Invoke-WebRequest http://localhost:8000/health` 返回 `{"code":0,"message":"ok","data":{"status":"UP",...}}`。

### Java 控制台（8088）

```powershell
Set-Location 'D:/graduation thesis/agentops/apps/console'
& 'D:/maven/apache-maven-3.9.10/bin/mvn.cmd' -q -DskipTests package
Set-Location 'D:/graduation thesis/agentops/apps/console/target'
& 'C:/Program Files/Java/jdk-17/bin/java.exe' -jar agentops-console-0.1.0.jar --agentops.config='D:/graduation thesis/agentops/config/user.project.json'
```

验证：`GET http://localhost:8088/api/health` 返回 `{code:0,message:"ok",data:{status,service,dbConfigured,agentReachable,agentBaseUrl}}`。

### Vue3 前端（5173）

```powershell
Set-Location 'D:/graduation thesis/agentops/apps/frontend'
npm install
npm run dev
```

`/api` 由 Vite 代理到 `http://localhost:8088`。浏览器打开 `http://localhost:5173`，左侧导航含「事故列表 / 连接器 / 通知记录」三个占位路由，壳层底部显示「引擎 可达 / MySQL 已配置」。



## 连接器与数据源（M2）

系统通过**连接器适配器**统一访问各类数据源：新增一个数据源只需实现适配器并注册，调用方代码无需改动。

| 适配器 | 提供方 | 能力 | 真实性 |
| --- | --- | --- | --- |
| `prometheus` | Prometheus | `metrics.query` | 真实（需 Prometheus 可达） |
| `logfile` | LogFile | `logs.search` | 真实（读本机实验床日志） |
| `trace` | LogTrace | `trace.query` | Mock（骨架适配器，未接实时源） |
| `service-state` | ServiceState | `service.state` | Mock（骨架适配器，未接实时源） |
| `deploy-history` | DeployHistory | `deploy.history` | Mock（骨架适配器，未接实时源） |
| `pagerduty` / `orchestrator` / `github` / `feishu` | 各自 | — | Mock（v1 不对接真实账号） |

**内置连接器清单**由代码定义（`connector/BuiltinConnectors.java`），启动时自动同步到 `connector` 表；用户在界面改的是状态与配置，清单本身不可增删。

数据源地址在 `config/project.template.json` 的 `datasources` 段配置：

```json
"datasources": {
  "prometheus": { "baseUrl": "http://127.0.0.1:19090" },
  "logs": { "rootDir": "D:/graduation thesis/cascade-fault-lab/logs" }
}
```

- Prometheus 有两条可达路径，**都经 SSH 隧道只读服务器 TSDB，服务器侧零改动**：
  - `http://127.0.0.1:19090` —— SSH 端口转发直连服务器 Prometheus（`ssh -N -L 127.0.0.1:19090:127.0.0.1:9090 root@<服务器IP>`）。**当前默认走这条**，不依赖任何本机 Docker 组件。
  - `http://127.0.0.1:19093` —— 本地控制面 Prometheus（`ops-monitoring/`）经 `remote_read` 读同一份 TSDB，需要 Docker Desktop 在跑。
- 日志直接读本机 `cascade-fault-lab/logs/<service>/app*.log`（JSON 行格式，时间戳在 `timestamp` 字段）。
- 配置中的密钥字段（password/secret/token/apiKey 等）读取时返回 `***` 掩码；保存时若仍为 `***` 则保留库中原值。

> **服务器 IP 会变**：阿里云实例停机再启动通常重分配公网 IP。当前地址 `218.244.141.27`（2026-12-19 确认可达）。地址变更后需要同步更新 `ops-monitoring/tunnel.ps1` 的 `$sshTarget`，否则隧道与远程取证全部失效。

## 接口清单（M1–M2）

统一响应体 `{code, message, data}`，`code=0` 成功；错误码前缀 `AUTH_/BUSINESS_/VALIDATION_/SYSTEM_`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/health` | 健康检查（引擎可达 + 数据库连通） |
| GET | `/api/incidents?status=&service=` | 事故列表（按状态分组） |
| GET | `/api/incidents/{id}` | 事故详情（含原始告警列表） |
| POST | `/api/incidents` | 手动录入事故 |
| PATCH | `/api/incidents/{id}/status` | 事故状态流转（非法跳转返回 40901） |
| PATCH | `/api/incidents/{id}/summary` | 更新摘要 / 根因 / 建议 |
| POST | `/api/incidents/{id}/diagnoses` | 建诊断任务（调用 Python 属 M3） |
| PATCH | `/api/diagnoses/{id}/status` | 诊断任务状态流转 |
| POST | `/api/webhook/alertmanager` | 接收外部告警（指纹去重 + 活动事故合并 + resolved） |
| GET | `/api/alerts?incidentId=` | 按事故查询原始告警 |
| GET | `/api/connectors` | 连接器卡片列表 |
| GET | `/api/connectors/{id}` | 连接器详情 |
| PUT | `/api/connectors/{id}/config` | 保存连接器配置（非法 JSON 返回 40001） |
| POST | `/api/connectors/{id}/connect` | 连接（触发真实连通性探测并回写状态） |
| POST | `/api/connectors/{id}/disconnect` | 断开 |
| POST | `/api/connectors/metrics/query` | 指标时序查询 |
| POST | `/api/connectors/logs/search` | 日志关键字检索 |
| GET | `/api/incidents/{id}/report` | 最新诊断报告（含证据、排除项、未获取项、来源标注） |
| GET | `/api/incidents/{id}/steps` | 调查步骤时间线（按轮次，含 `origin` 来源：agent / reconstructed） |
| POST | `/api/incidents/{id}/review` | 提交人工复核（`accepted` 采纳 / `deviated` 有偏差 + 备注），返回更新后的事故 |
| GET | `/api/incidents/{id}/evidence` | 证据账本（扁平列表，每条带 support / rule_out / not_obtained 立场） |
| GET | `/api/incidents/{id}/topology` | 服务拓扑（从 traces.json 真实重建的依赖边与节点自耗时） |
| GET | `/api/incidents/{id}/funnel` | 告警漏斗（同簇 ±5 分钟 → 剥离次生 → 根因候选 → 待核查，含数量守恒） |

## 诊断产物与取证视图（M2.5）

M2.5 是插入的自定义里程碑（不属于 Aurora 规格的 M0–M6），目的是在 M3 之前把旧原型的视觉资产与真实历史诊断数据搬进新工程，避免 M4 才发现要重做前端。

### 后端落库结构

| 表 | 用途 |
| --- | --- |
| `diagnosis_report` | 诊断报告（结论、置信度、根因服务、故障类型、证据 JSON、排除项 JSON、未获取项 JSON、模型、费用、来源标注） |
| `diagnosis_step` | 调查步骤时间线，`origin` 区分 `agent`（真实工具调用）与 `reconstructed`（由报告还原） |
| `evidence` | 支持性证据（每条带 `supports` 立场）；排除项与未获取项随报告 JSON 列存储，查询时再装配 |

### 取证视图口径

- **服务拓扑**：从事故窗口内的 `traces.json` 真实重建服务依赖边与节点自耗时，不硬编码边。节点状态分 `root` / `affected` / `suspect` / `healthy`，其中「受影响」= 根因在真实调用链上的直接下游。样本根目录默认 `D:/graduation thesis/server-data-live`（`agentops.samples.root`），按事故开始时间匹配 `incident_<yyyyMMdd_HHmmss>` 目录，容差 2 分钟；**样本不复制进仓库**，始终读原始取证产物。
- **告警漏斗**：同簇告警（事件窗口 ±5 分钟）→ 根因服务的直接下游判次生剥离 → 根因服务的多条告警合并计 1 个候选 → 其余待核查。**数量守恒**：原始 = 剥离 + 候选 + 待核查。
- **证据账本**：扁平列表，支持性证据编号 `E01`、排除项 `X1`、未获取项 `N1`，每条带 `supports` 立场。

### 种子数据（真实历史产物）

`infra/db/seed/` 下是 **2026-12-16 13:21:17 事故窗口的真实诊断产物**（`out_console_34/run_1.json`），不是构造的假数据：

| 文件 | 内容 |
| --- | --- |
| `report_run_1.json` | 真实报告（8 条证据 / 5 项排除 / 4 项未获取） |
| `summary.json` | 该次评测汇总（deepseek-chat、费用 0.032433 元、三轮结论一致、上下文 10137 字符） |
| `alerts_97.json` | 真实告警簇（4 条 p95_ms 告警） |
| `steps_reconstructed.json` | 由报告还原的 5 步调查步骤（`origin=reconstructed`） |

重新生成并导入（幂等，可重复执行）：

```powershell
Set-Location 'D:/graduation thesis/agentops/infra/db/seed'
& 'C:/Users/况一炜/.local/bin/uv.exe' run python generate_seed_sql.py   # 直接写出 UTF-8 无 BOM 的 seed.sql
& powershell -ExecutionPolicy Bypass -File 'D:/graduation thesis/agentops/infra/db/seed/import_seed.ps1'
```

导入后应得到：`incident` 4 条、`alert` 4 条、`diagnosis_report` 1 条、`evidence` 8 条、`diagnosis_step` 5 条。

> **诚实性约定（硬约束）**：种子数据只写真实产物里存在的字段。真实报告产物只有 `verdict` / `confidence` / `root_cause_service` / `fault_type` / `evidence` / `ruled_out` / `not_obtained` / `explanation` 八个字段，**没有 `next_steps`**，因此种子的 `next_steps` 为 NULL，前端如实显示「原始诊断产物未包含处置建议字段」。同理，真实告警负载没有 `severity` 字段，事故严重级别按系统自身默认（`medium`）填充，`urgency` / `priority` 留空。绝不手工补写内容让历史报告看起来比真实产物更完整。

## 诊断链路（M3 Agent 工具调用闭环）

一次诊断由 Java 控制台编排、Python 诊断引擎执行、以工具调用循环取证，全链路不依赖 MQ/Redis：

```
POST /api/incidents/{id}/diagnoses
        │  Java: 建 diagnosis_task(PENDING) → 事故 INVESTIGATING → 调 Python
        ▼
Python POST /diagnose  (后台线程执行)
        │  messages 数组 + tools 循环：决策 → 执行工具 → 观察入账 → 再决策 → JSON 结论
        │  工具 → Java 工具网关 POST /api/agent/tools/{tool} → ConnectorService.query(capability)
        ▼
回调 Java  POST /api/internal/runs/{taskId}/steps      每轮一条步骤（origin=agent）
            POST /api/internal/runs/{taskId}/complete   报告 + 证据 + 事故摘要/状态收敛
```

### 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/incidents/{id}/diagnoses` | 提交诊断（`{"method":"agent"}`），建任务并派发到 Python；Python 不可达时任务与事故置 FAILED 并记录错误 |
| POST | `/api/agent/tools/{tool}` | Agent 工具网关：`query_metrics` / `query_logs` / `get_trace` / `get_service_state` / `get_deploy_history` → 连接器能力查询，保留 `mock` 标注 |
| POST | `/api/internal/runs/{taskId}/steps` | 内部回调：写一步调查步骤（需头 `X-Internal-Token`） |
| POST | `/api/internal/runs/{taskId}/complete` | 内部回调：落库报告/证据、更新事故摘要与状态、任务 COMPLETED/FAILED（重复回调幂等） |
| POST | `/api/agent` 的 `GET /diagnose/{taskId}`（Python 8000） | 查询 Python 侧任务状态（`taskId` 或提交返回的 `traceId`） |

### 内部令牌与密钥

- **一次性内部令牌**：Java 每次派发时生成随机令牌，随请求下发 Python；Python 回调在 `X-Internal-Token` 头原样带回，Java 校验令牌与任务匹配，不匹配/缺失返回 40101。令牌存在内存映射（任务 id → 令牌），服务重启后丢失，未完成任务的回调会被拒绝。
- **LLM 密钥**：读取顺序为 配置 `llm.apiKey` → 环境变量 `llm.apiKeyEnv`（默认 `DEEPSEEK_API_KEY`）→ `.env` 文件 `llm.envFile`（默认 `D:/item/ops-agent/.env`）。密钥不写入代码、日志、数据库或接口返回。
- **预算**：`llm.maxBudgetYuanPerRun`（默认 0.08 元）为单任务累计费用上限，按 DeepSeek 官方价目表（空闲/高峰双档）估算；调用后越线也立即停止并降级 `abstain`。`agent.maxRounds`（默认 5）限制工具调用轮数。

### 工具集

| 工具 | 数据源 | 说明 |
| --- | --- | --- |
| `query_metrics` | Prometheus（经 Java 工具网关） | 返回**摘要化**时序：first/last/min/max/mean + 首尾点（不返回完整序列） |
| `query_logs` | 日志文件（经 Java 工具网关） | 返回 matchCount + 前 3 条样本 |
| `get_service_state` | 服务状态骨架（经 Java 工具网关） | 摘要化 `serviceStates`，保留 `mock: true` |
| `get_trace` | 调用链骨架（经 Java 工具网关） | 透传 `traceId`，摘要化 `traces`，保留 `mock: true` |
| `get_deploy_history` | 部署历史骨架（经 Java 工具网关） | 摘要化 `deployments`，保留 `mock: true` |

> **5 个工具全部走 `POST /api/agent/tools/{tool}` 同一条链路**：Python 只负责 schema、摘要与账本，数据访问与 `mock` 标注由 Java 连接器适配器负责；换源时只需替换/新增 Java 适配器，agent 侧无感知。

### 输出契约

`verdict ∈ {likely, possible, unlikely, abstain}`；`confidence ∈ {strong, moderate, weak}`；
`fault_type ∈ {cpu, memory, network, mq, slow_sql, disk, exception}`（旧口径 `oomkilled/net_loss/net_delay/mem/mq_block` 归一化到上面集合）。
非法 JSON 或非法枚举降级 `abstain` 并在报告 explanation 说明原因。

### 标签隔离

上下文只由事故字段、原始告警与工具观察拼装；发起第一次模型调用前对**外部上下文**（不含我们自己的 system 提示词）做泄漏词自检（`label.json` / `root_cause_type` / 注入参数等），命中即拒绝发起模型调用。

### 手动触发与观察

```powershell
# 触发一次诊断（三端需已启动：Java 8088、Python 8000）
$res = Invoke-WebRequest -Uri 'http://127.0.0.1:8088/api/incidents/9003/diagnoses' `
  -Method Post -ContentType 'application/json' -Body '{"method":"agent"}' -UseBasicParsing
$res.Content
# 等待完成后查看报告 / 步骤 / 证据
(Invoke-WebRequest 'http://127.0.0.1:8088/api/incidents/9003/report' -UseBasicParsing).Content
(Invoke-WebRequest 'http://127.0.0.1:8088/api/incidents/9003/steps' -UseBasicParsing).Content
(Invoke-WebRequest 'http://127.0.0.1:8088/api/incidents/9003/evidence' -UseBasicParsing).Content
```

> **注意**：JDK `HttpClient` 默认会尝试 h2c 升级，Python uvicorn 的 h11 解析器会拒收（表现为 400 空 body）；`AgentClient` 已显式固定 HTTP/1.1，改动时勿去掉。

## 取证工作台（M4 RCA 时间线 + 人工复核）

事故详情页的右侧栏由四块组成：Current Summary → 诊断结论（`ReportCard`）→ 人工复核（`ReviewPanel`）→ 调查步骤时间线（`StepsTimeline`）→ 证据账本（`EvidenceLedger`）。

- **时间线回放**：步骤按轮次展示，每步含 `origin` 标签（实时工具调用 / 由历史报告还原）、命令块（工具名 + 摘要）与证据引用胶囊；支持「从头回放 / 下一步 / 播放 / 展开全部」。点击证据引用会高亮并滚动到证据账本对应条目，报告卡片中的证据编号胶囊同样可点击联动。
- **术语高亮**：报告正文对根因服务名与故障类型术语做安全高亮（分段渲染，不使用 `v-html`）。
- **人工复核**：`POST /api/incidents/{id}/review`，结论 `accepted`（采纳）/ `deviated`（有偏差，必须填写备注），落库到事故的 `review_status / review_note / reviewer / reviewed_at` 四列，缺省复核人 `console`；无诊断报告时不可复核；复核结论独立于诊断报告在详情页展示。
- **工具链路**：`get_service_state` / `get_trace` / `get_deploy_history` 也改为经 Java 工具网关调用（服务状态与部署历史由骨架适配器返回 `mock: true` 占位），5 个工具同一条链路。

## 质量门禁

在 `agentops/` 下执行：

```powershell
# 1. OpenSpec 校验
openspec validate --all

# 2. 空白/冲突标记检查
git diff --check

# 3. Java 测试
Set-Location 'D:/graduation thesis/agentops/apps/console'
& 'D:/maven/apache-maven-3.9.10/bin/mvn.cmd' -q test

# 4. Python 静态检查与测试
Set-Location 'D:/graduation thesis/agentops/apps/agent'
uv run ruff check .
uv run pytest

# 5. 前端类型检查、测试、构建
Set-Location 'D:/graduation thesis/agentops/apps/frontend'
npm run typecheck
npm run test
npm run build
```

## OpenSpec 工作流

```powershell
openspec new change <name>            # 新建 change
openspec status --change <name>       # 查看产物进度
openspec validate <name>              # 校验 change
openspec archive <name>               # 归档已完成的 change
```

已完成：`m0-foundation`（M0 脚手架与约定，规格已发布到 `openspec/specs/`）。
已完成：`m1-incident-domain`（M1 事故域 + 告警接入）、`m2-connector-layer`（M2 连接器抽象 + 数据源接入，规格已发布为 `connector-registry` 与 `datasource-query`）。
已完成：`m2-5-forensics-view`（M2.5 诊断产物底座 + 取证视图，规格已发布为 `diagnosis-artifacts` 与 `incident-forensics`）。
已完成：`m3-agent-loop`（M3 Agent 工具调用闭环 + 诊断编排，规格 `agent-tool-loop` 与 `diagnosis-orchestration`）。
已完成：`m4-rca-timeline-review`（M4 RCA 时间线 + 报告增强 + 人工复核 + 前端对接；并入「5 个工具全部经 Java 网关」，规格发布 `diagnosis-review` 并更新 `agent-tool-loop` / `diagnosis-artifacts` / `datasource-query`）。
当前 change：无（下一步 M5：通知 + 评测框架接入）。
