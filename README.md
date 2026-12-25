# AgentOps 智能运维诊断系统

毕业设计《基于大语言模型的智能运维诊断系统设计与实现》的新工程仓库。采用 OpenSpec（spec-driven，简体中文）做规范驱动开发。

## 目录

| 路径 | 说明 |
| --- | --- |
| `apps/console` | Java 控制台后端（Spring Boot 3.3.5 + Java 17 + Maven + MyBatis，端口 8088，包 `com.ecut.agentops`） |
| `apps/agent` | Python 诊断引擎（FastAPI + Pydantic v2，uv 管理，端口 8000，包 `agentops_agent`） |
| `apps/frontend` | Vue3 前端工作台（Vue 3.5 + Vite 7 + Pinia + Vue Router 4 + Element Plus，默认暖白主题、可切暗色，端口 5173） |
| `config` | 配置模板 `project.template.json`（入库，无密钥）与本机配置 `user.project.json`（git 忽略，含密码） |
| `infra` | 基础设施说明与数据库初始化脚本（`infra/db/init.sql`，MySQL 8 用本机服务，不走 Docker） |
| `infra/db/seed` | 真实历史诊断产物种子（生成脚本 + 幂等导入脚本 + 产物 JSON），详见下文「种子数据」 |
| `apps/console/src/main/resources/mapper/` | MyBatis Mapper XML（`Incident` / `Alert` / `DiagnosisTask` / `User` / `Connector` / `ConnectorRoute` / `DiagnosisReport` / `DiagnosisStep` / `Evidence` / `Notification` / `TopologyVersion` / `TopologyNode` / `TopologyEdge` / `TopologySyncState`） |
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

建表：`user` / `incident` / `alert` / `diagnosis_task` / `connector` / `connector_route` / `evidence` / `diagnosis_report` / `diagnosis_step` / `notification` / `topology_version` / `topology_node` / `topology_edge` / `topology_sync_state`。MyBatis 侧不自动建表，Mapper XML 与表结构的偏差会在集成测试中直接暴露（测试用 H2 schema：`apps/console/src/test/resources/schema-h2.sql`）。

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

`/api` 由 Vite 代理到 `http://localhost:8088`。浏览器打开 `http://localhost:5173`，左侧导航含「开始使用 / 事故列表 / 服务拓扑 / 连接器 / 通知记录」，壳层底部显示「引擎 可达 / MySQL 已配置」。

顶栏右侧有配色开关：`暖白 / 暗色` 段控 + 4 个强调色色点（赤陶 / 松绿 / 赭石 / 梅紫）。选择写入 `localStorage`（`agentops-theme`、`agentops-accent`），刷新后保持；答辩投影建议暖白。



## 连接器与数据源（M2）

系统通过**连接器适配器**统一访问各类数据源：新增一个数据源只需实现适配器并注册，调用方代码无需改动。

| 适配器 | 提供方 | 能力 | 真实性 |
| --- | --- | --- | --- |
| `prometheus` | Prometheus | `metrics.query` | 真实（需 Prometheus 可达） |
| `logfile` | LogFile | `logs.search` | 真实（读本机日志/样本，用于离线回放与评测） |
| `loki` | Loki | `logs.search` | 真实（默认日志源：控制面本地 Docker Loki，服务器 Fluent Bit 只读采集并经 SSH 反向隧道推送） |
| `ssh-log` | SshLog | `logs.search` | 真实（显式回退源：只读 SSH 实时检索服务器日志，Loki 不可用时手动切回） |
| `log-trace` | LogTrace | `trace.query` | 真实（从控制面本地 Loki 日志按 traceId 重建调用链，不再读取样本 `traces.json`） |
| `docker-state` | Docker | `service.state` | 真实（只读 SSH `docker inspect` + Prometheus 窗口指标） |
| `docker-deploy` | Docker | `deploy.history` | 真实（只读 SSH `docker inspect` 容器创建/启动事实） |
| `alert-history` | AlertHistory | `alerts.query` | 真实（按当前组织读取 MySQL 告警历史与事故簇） |
| `service-topology` | ServiceTopology | `service.topology` | 真实（读取受管拓扑版本，无版本时返回可读错误） |
| `github` | GitHub | — | Mock（v1 不对接真实账号） |

> 骨架 Mock 适配器（`trace` / `service-state` / `deploy-history` / `alert-source` / `service-catalog`）与 `SkeletonAdaptersConfig`、`TraceTopologyService` 已删除；路由 `available` 与 `instances` 只列出真实适配器。

**内置连接器清单**由代码定义（`connector/BuiltinConnectors.java`），启动时自动同步到 `connector` 表；用户在界面改的是状态与配置，清单本身不可增删。

数据源与路由在 `config/project.template.json` 配置（`config/user.project.json` 会递归深合并，只覆盖同名叶子字段）：

```json
"datasources": {
  "prometheus": { "baseUrl": "http://127.0.0.1:19093" },
  "loki": { "baseUrl": "http://127.0.0.1:13100" },
  "logs": {
    "rootDir": "D:/graduation thesis/cascade-fault-lab/logs",
    "sshTarget": "root@118.31.111.236",
    "remoteRoot": "/opt/cascade-fault-lab/logs"
  },
  "docker": { "sshTarget": "root@118.31.111.236" }
},
"connectors": {
  "routes": {
    "metrics.query": "prometheus",
    "logs.search": "loki",
    "trace.query": "log-trace",
    "service.state": "docker-state",
    "deploy.history": "docker-deploy"
  }
}
```

- Prometheus 有两条可达路径，**都经 SSH 隧道只读服务器 TSDB，服务器侧零改动**：
  - `http://127.0.0.1:19090` —— SSH 端口转发直连服务器 Prometheus（`ssh -N -L 127.0.0.1:19090:127.0.0.1:9090 root@<服务器IP>`）。本机 `user.project.json` 当前覆盖为这条，不依赖任何本机 Docker 组件。
  - `http://127.0.0.1:19093` —— 本地控制面 Prometheus（`ops-monitoring/`）经 `remote_read` 读同一份 TSDB，需要 Docker Desktop 在跑。
- 日志默认由 `loki` 从控制面本地 Loki 按服务标签、关键字与时间窗检索（服务器 Fluent Bit 只读采集经 SSH 反向隧道推送，详见下文 Loki 章节）；`ssh-log` 保留为显式回退源，在诊断请求时**按需只读 SSH** 检索服务器 `/opt/cascade-fault-lab/logs/<service>/`（无关键字时 `tail -n 2000 app.log`，有关键字时 `grep -F -- '*.log' | tail -n 3000`，再由 Java 侧按时间窗过滤、保留最新 `limit` 条）；本地 `logfile` 读 `cascade-fault-lab/logs`，用于离线回放与评测。
- 配置中的密钥字段（password/secret/token/apiKey 等）读取时返回 `***` 掩码；保存时若仍为 `***` 则保留库中原值。
- 输入契约相关配置键（`config/project.template.json`，`user.project.json` 可覆盖）：`agent.timeWindow.{preMarginSeconds=60, postMarginSeconds=60, maxWindowSeconds=600}`（事故时间窗前后余量与最大窗口，超出时 `windowClamped=true`、`clampReason=max_window`）；`retention.{metricsHours=168, logsHours=168}`（查询时间窗结束时间早于保留期起点时返回 `notObtained=true`、`notObtainedReason=retention_exceeded`，`alerts.query` 不套用数据源保留期）；`trace.maxLines=20000`（`log-trace` 从 Loki 分页读取的最大行数，触顶标 `truncated=true` 与 `partial=true`）；`capture.sshTarget` 作为 Docker SSH 目标回退链末端。

### 服务目录与标签映射（service-catalog-label-mapping）

- **服务目录不新建表**：`GET /api/service-catalog` 从当前组织受管拓扑**最新版本的 active 节点**派生服务条目（规范服务名、显示名、kind、来源、是否锁定、首末发现时间），并携带该目录来源的版本号与版本来源；服务身份以受管拓扑节点为**唯一真相源**，不产生第二份名单。无拓扑版本时返回空目录并给出说明，不伪造服务。
- **标签映射独立建表**：`service_label_mapping`（`org_id + service_name + adapter_type + label_key → label_value`，四列唯一键，支持同一服务同适配器多标签，如 K8s 的 `namespace` + `app`）。接口：`GET /api/service-catalog`（目录+映射摘要）、`GET /api/service-catalog/services/{name}/mappings`、`POST /api/service-catalog/mappings`（admin/editor，upsert）、`DELETE /api/service-catalog/mappings/{id}`（admin，跨组织按不存在处理）。标签键须为合法标签名，值非空且不含引号/换行/反斜杠；保存与删除**不生成新拓扑版本**。
- **查询期生效**：`ConnectorContext` 新增不可变 `labels` 快照，`ConnectorService` 在执行适配器前按 `orgId + adapterType + serviceName` 解析映射并构进本次调用的上下文。Prometheus 有映射时拼 `metric{app="order",namespace="prod"}`，Loki 有映射时按映射构造选择器；**无映射时行为逐字不变**（Prometheus 仍 `service="X"`、Loki 仍用 `serviceLabel`）。映射解析结果进入溯源 `labelsApplied`，换算后的选择器体现在 `query`，因此"规范服务名 → 实际标签值"可追溯。
- **service.topology 转正**：新增 `ManagedTopologyConnectorAdapter`（type `service-topology`、真实源、`priority=50`），读取受管拓扑版本返回 active 节点与两端 active 的边，`mock=false`，溯源带版本号与来源；`service-catalog` 骨架 bean 已移除；`alerts.query` 已由真实源 `alert-history` 提供。组织无拓扑版本时返回可读错误，不返回伪造拓扑。
- **前端**：新增「服务目录」页（导航与路由 `/service-catalog`），展示目录来源版本与服务列表，映射按适配器分组；admin/editor 可新增/修改映射、admin 可删除（删除带二次确认），非 admin/editor 只读；保留既有服务拓扑页作为版本账本与差异确认界面，不合并。
- **迁移**：已有库执行 `infra/db/migrate-service-label-mapping.sql`（幂等建表）。
- **端到端实测**（2026-12-22，默认组织 1，控制台 8088）：目录返回版本 `v4（deploy_sync）`、**7 个服务**（含 1 个 `discovered` 节点）；保存 `order-service` 的 `prometheus/app=order` 与 `prometheus/namespace=prod` 两条映射后，查询下发 `process_cpu_usage{app="order",namespace="prod"}`、溯源 `labelsApplied={"namespace":"prod","app":"order"}`；**无映射的 `product-service` 仍下发 `process_cpu_usage{service="product-service"}` 且 `labelsApplied={}`**；非法标签值返回 400 + 40001；跨组织删除映射返回 404 + 40401；`service.topology` 返回 `mock=false`、7 节点 7 边、溯源 `受管拓扑版本 v4（deploy_sync）`；预检 `service.topology` `switchable=true`、`candItems=14`（节点+边），预检 `alerts.query` `candItems=1`（占位告警，`mock=true`）。
- **费用**：0 元（不调用大模型）。

### 外部候选拓扑导入与差异确认（topology-candidate-diff-confirm）

- **定位**：受管拓扑是**版本账本**（保存事故时刻生效的版本、人工确认、可回滚）。外部拓扑源（K8s / OTel / CMDB 等）只提**候选**，由人做**差异确认**后才落成新版本；界面不提供"手工画拓扑"作为主入口。
- **候选存储**：新增 `topology_candidate` 表（`org_id`、`source`、`note`、`payload`（节点与边的 JSON 原始快照）、`status`（`pending` → `applied` / `discarded`）、`applied_version_id`、`created_at`）。候选是外来物的原始快照，不展开子表、不参与按版本查询；按组织隔离，终态保留供审计。
- **接口**：`POST /api/topology/candidates`（admin/editor，导入并返回差异）、`GET /api/topology/candidates?status=`（列表，创建时间倒序）、`GET /api/topology/candidates/{id}`（详情，差异按当前最新版本重算）、`POST /api/topology/candidates/{id}/confirm`（admin/editor）、`POST /api/topology/candidates/{id}/discard`（admin/editor）；跨组织按不存在处理（40401）。
- **导入校验**：来源须匹配 `[A-Za-z0-9._-]{1,64}`（统一小写）、至少一个节点、服务名合法且唯一、边端点必须存在于候选节点、禁止自环与重复边、`kind` 仅 `business/middleware/external`；任一不合法返回 40001 且**不写入候选**。
- **差异分组**（基线 = 当前组织最新受管拓扑版本）：`addedNodes`（新增）、`reactivatedNodes`（基线非活跃）、`changedNodes`（`kind` 变化）、`deactivatedNodes`（候选未包含、可下线）、`blockedNodes`（**受保护**：`locked=true` 或 `source=manual`，永不自动下线）、`addedEdges`（新增边）、`retainedEdges`（候选未包含的既有边，**只展示不删除**，与部署同步语义一致）。
- **确认应用**：请求体支持 5 个按组开关（`applyAddedNodes/applyReactivatedNodes/applyDeactivatedNodes/applyChangedNodes/applyAddedEdges`，缺省全接受）与排除清单（`excludeNodes` 服务名、`excludeEdges` 形如 `a->b`）；以最新版本快照为底合并：新增节点与新增边写 `source=external`、恢复节点置 active 并刷新 `lastSeenAt`、下线仅作用于 `deactivatedNodes`、属性变化更新 `kind`，既有边原样保留；生成 `source=candidate` 新版本并记录 `applied_version_id`。**无结构变化返回 40001「没有可应用的候选变更」且不生成版本**；终态候选再次确认/丢弃返回 40001。
- **前端**：服务拓扑页顶部新增「导入外部候选」（来源、备注、候选 JSON 文本域，前端先校验来源与 JSON 结构），提交后直接打开「候选差异确认」弹窗：按分组展示并可勾选/按组开关，`blockedNodes` 与 `retainedEdges` 只读展示并给出原因，确认后提示新版本号并刷新当前版本、历史版本与候选列表；页面底部「外部候选」表展示候选状态（待确认/已应用/已丢弃）与差异摘要，待确认候选可丢弃；已处理候选与查看者角色只读。
- **迁移**：已有库执行 `infra/db/migrate-topology-candidate.sql`（幂等建表）。
- **端到端实测**（2026-12-23，默认组织 1，控制台 8088）：基线 `v4（deploy_sync，7 节点 7 边）` → 导入 `kubernetes` 候选得到差异「新增 `search-service`、`order-service` kind 由 `business→middleware`、可下线 `notify-service`/`ops-log-collector`、新增边 `order-service->search-service`、保留边 `order-service->notify-service`」→ 确认（排除 `notify-service`）生成 `v5（candidate）`，`search-service` 为 `external` 且活跃、`notify-service` 保留活跃、`order-service` 变 `middleware`、新增边来源 `external`；无变化候选确认返回 40001 且版本数不变；已应用候选再次确认/丢弃均返回 40001；未知端点导入返回 40001；丢弃后状态 `discarded` 且不可再确认；人工锁定 `gateway-service` 并新增 `custom-db`（manual）后，候选缺这两者时进入 `blockedNodes`，确认后两者仍活跃、其余非受保护节点按建议下线。实测数据已清理（拓扑回到 `v1 seed`，候选表清空）。
- **费用**：0 元（不调用大模型）。

### 能力契约与查询溯源（capability-contract-provenance）

- **能力清单（7 项）**：`metrics.query`（时序）、`logs.search`（日志与命中计数）、`trace.query`（调用链条目）、`service.state`（服务状态）、`deploy.history`（部署条目）、`alerts.query`（活动告警条目：指纹/告警名/服务/级别/状态/开始时间/摘要/标签）、`service.topology`（拓扑节点与依赖边）。`Query.CAPABILITIES` 是唯一真相源，路由服务直接引用它，避免两处漂移；能力清单扩展后 `ensureInitialized` 只补缺失能力（`auto`），不覆盖既有路由。
- **结果信封（加法式）**：统一结果保留既有字段（`source`/`mock`/`series`/`logs`/`traces`/`serviceStates`/`deployments`/`matchCount`/`truncated`/`error`），新增 `alerts`、`topology` 载荷与 `provenance`；既有静态工厂（`ofSeries`/`ofLogs`/`ofTraces`/`ofServiceStates`/`ofDeployments`）与 10 参构造保持可用，新增 `ofAlerts`/`ofTopology`/`withProvenance`/`withPartial`。
- **溯源字段**：`adapterType`、`connectorId`、`connectorName`、`environment`、`query`（下发的 PromQL/LogQL/SSH 命令摘要）、`timeRange` 与 `timeRangeDefaulted`（时间窗是否由后端补齐默认窗口）、`latencyMs`、`partial` 与 `partialReason`、`fetchedAt`。`query` 由适配器 `describeQuery` 生成，只含查询条件，**不含任何配置值或密钥**（`Provenance.toString()` 亦不输出配置）。
- **实例绑定**：`ConnectorService.executeRoute` 是唯一知道"实际用了哪个实例"的位置，统一包装溯源——`instance:<id>` 用该实例行、适配器类型/`auto` 用解析出的默认实例行；因此溯源天然携带实例 ID 与环境，与上一变更的实例模型对接。
- **部分失败**：组合能力（`docker-state` = docker inspect + Prometheus 窗口指标）在指标子查询失败时置 `partial=true` 与 `partialReason` 并**保留已获取的容器事实**，不再整体报错；全部成功则不标部分失败。
- **骨架适配器已移除**：`alerts.query` 与 `service.topology` 均已由真实适配器提供（`alert-history` / `service-topology`，`mock()=false`）；`SkeletonAdaptersConfig` 与 `SkeletonConnectorAdapter` 已删除，路由 `available` 与 `instances` 跳过 `mock()==true` 的适配器，`auto` 只选择真实适配器，没有可用真实适配器时返回可读错误，**不返回 Mock 占位**。
- **Agent 工具**：新增 `query_alerts` → `alerts.query`、`get_topology` → `service.topology`（共 7 个工具，全部经 Java 工具网关）；工具摘要统一保留 `provenance`，证据账本定位标识优先使用 `query` 与 `timeRange`（部分失败时附原因），使每条证据可回溯到具体实例与查询条件。
- **接口**：`GET /api/connectors/routes` 现返回 7 项能力与实例列表；`POST /api/connectors/routes/preflight` 对 7 项能力均可用，`current`/`candidate` 试查摘要均携带 `provenance`；连接器查询接口与工具网关响应都包含 `alerts`/`topology`/`provenance`。
- **端到端实测**（2026-12-22，默认组织 1，控制台 8088）：路由返回 **7 项能力**；`logs.search`（真实源 `loki`）溯源 `adapterType=loki`、`connectorId=305`、`environment=default`、`query={service="product-service"}`、`timeRange=默认窗口`、`defaulted=true`、`latencyMs=96`；`query_alerts` 返回 `mock=true`、1 条占位告警（`MockAlert`）、溯源 `alert-source`；`get_topology` 返回 `mock=true`、0 节点 0 边；预检 `alerts.query` `switchable=true`、`candidate.provenance.adapterType=alert-source`；预检 `logs.search` 溯源带实例与环境；`get_service_state` 返回容器事实且 `partial=false`。
- **费用**：0 元（不调用大模型）。

### 数据源路由与适配器切换（业务无感知）

- 调用方只按**能力**查询（`logs.search` / `trace.query` / `service.state` / `deploy.history` / `metrics.query`），不感知具体适配器；新增数据源只需实现 `ConnectorAdapter` 并注册，再改路由。
- 路由语义：
  - 显式路由（如 `ssh-log`、`logfile`、`log-trace`）只调用指定适配器；失败返回可读 `error`，**不静默换源、不回退 Mock**。
  - `auto` 按 `priority()` 优先尝试真实适配器，全部失败返回真实错误，**不回退 Mock 适配器**。
- 运行时切换接口：`GET /api/connectors/routes` 查看当前路由与可选适配器；`PUT /api/connectors/routes` 传 `{"logs.search":"logfile"}` 切换；切换前可用 `POST /api/connectors/routes/preflight` 做只读预检（目标探活 + 当前/目标同一示例请求试查对比，返回 `switchable/blockingReason`，不修改路由与连接器状态）。路由按组织持久化到 `connector_route` 表，重启后保持且不同组织互不影响；已有库执行 `infra/db/migrate-connector-route.sql`（幂等）。默认值只在组织首次初始化时从 `connectors.routes` 复制，之后不覆盖用户修改。
- 可复现演示（控制台与隧道已启动时）：

```powershell
powershell -ExecutionPolicy Bypass -File 'D:/graduation thesis/agentops/scripts/demo-adapter-switch.ps1'
```

  脚本依次以默认 `ssh-log` 查询、切到 `logfile` 用同一请求查询、再在 `finally` 中恢复 `ssh-log`；两侧返回结构一致（`source/mock/logs/matchCount/truncated`），只有 `source` 与日志时间不同。

### 运行时上下文隔离（connector-runtime-context）

- 适配器无状态：`ConnectorAdapter` 只接收每次调用的不可变 `ConnectorContext`（`orgId / connectorId / adapterType / config` 快照），不再保存 `baseUrl` 等租户可变字段，也不在运行时读取全局 `ProjectConfig`。
- 按组织解析：`ConnectorService` 每次探测/查询按 `orgId + adapterType` 从 `connector` 表构造上下文；查询中途保存新配置只影响下一次调用，在途请求使用开始时快照。
- `auto` 只在当前组织已配置的连接器中按真实优先尝试；缺失连接器返回可读错误，不回退其他组织或全局配置；`docker-state` 通过 `ConnectorContextResolver` 读取同组织 Prometheus 配置。
- 密钥边界：上下文 `toString` 不输出任何配置值，密钥字段显示 `***`；适配器错误消息不回显配置值。

### 配置表单、首次引导与路由切换界面（connector-onboarding-forms）

- **配置 schema 元数据**：`GET /api/connectors` 与详情返回的每个连接器新增 `configSchema`（`key / label / type / required / secret / placeholder / help`），只描述字段不含任何配置值。内置 schema：`prometheus`（`baseUrl` 必填 + `apiToken` 可选密钥）、`loki`（`baseUrl` 必填 + `tenant` + `bearerToken` 密钥 + `serviceLabel` + `extraSelector`）、`logfile`（`rootDir`）、`ssh-log`（`sshTarget` 必填 + `remoteRoot` 可选）、`docker-state` / `docker-deploy`（`sshTarget`）、`log-trace`（`baseUrl` 必填 + `tenant` + `bearerToken` 密钥 + `extraSelector`）；Mock 适配器返回空列表。密钥字段由 `ConnectorContext.isSecretKey` 判断并标记为 `secret=true` 与 `password` 输入类型。
- **前端配置弹窗**：有 schema 时按字段渲染表单（必填星号、占位与帮助文本、密钥 password 输入）；保存时以原配置 JSON 为底仅覆盖 schema 字段，未知字段保留，`***` 掩码原样回传后端；无 schema 时仍使用 JSON 文本域与合法性校验。
- **首次引导状态**：`GET /api/onboarding` 按当前登录组织只读返回 `completed / connectors / topology`：`connectors.ready` = 至少一个 `connected` 真实连接器（Mock 不计）；`topology.ready` = 最新版本节点数 > 0 且（默认组织 1 或来源不是 `seed`），非默认组织的种子拓扑视为未完成并提示编辑或部署同步。接口不写入数据库、不触发拓扑种子，也不返回任何配置值。
- **首次引导页**：前端路由 `/onboarding`（导航「开始使用」）展示连接器与拓扑两步状态、计数（已连接/总数、版本/节点/边/来源）、提示与跳转按钮，完成时展示「接入已完成」横幅，并给出「查看事故 / 接入告警（通知记录）」下一步入口；加载失败可重试。
- **连接器空状态**：列表为空时保留 `el-empty` 与「暂无连接器」文案，增加「查看接入引导」（跳转 `/onboarding`）与「刷新」。
- **路由切换界面**：连接器页新增「数据源路由切换」卡片，读取 `GET /api/connectors/routes` 展示各能力标签、当前路由与可选适配器（含 `auto`）；管理员选择新路由时先打开「数据源切换预检」弹窗并调用 `POST /api/connectors/routes/preflight`，仅 `switchable=true` 可点击「确认切换」，确认后才 `PUT /api/connectors/routes` 保存到当前组织并提示成功/失败；预检阻断、预检接口/响应异常或切换失败均保持原路由且不乐观更新，支持重试/取消；非管理员看到只读提示且控件禁用；路由加载失败展示错误与重试。接口返回异常形状时静默不渲染卡片。

### 连接器实例与实例路由（connector-instance-routing）

- **实例模型**：`connector` 表新增显式 `adapter_type`（适配器类型）与 `environment`（环境标识，缺省 `default`），唯一键仍为 `(org_id, name)`，因此同一组织可同时维护同一适配器类型的多个实例（如「Loki 日志」与「Loki 预发」）。内置清单同步为当前组织写入带显式 `adapter_type` 的默认实例，不覆盖已有实例的用户配置、状态与环境。
- **创建实例接口**：`POST /api/connectors`（`@RequireRole({"admin"})`），请求体 `{ name, adapterType, environment?, config? }`；名称在当前组织内唯一且 ≤128 字符、适配器必须已注册、环境缺省 `default` 且 ≤32 字符、未提供配置时使用该适配器的默认配置模板（提供时必须是合法 JSON 对象）；校验失败返回 40001 且不写入数据库，非管理员 40301。连接器视图新增 `adapterType`（显式列优先，旧数据回退内置名称反查）与 `environment`，仍只返回脱敏后的配置。
- **路由目标**：`auto` / 适配器类型（解析为该类型**默认实例**，即 `adapter_type` 匹配且 id 最小的一行）/ `instance:<connectorId>`（绑定具体实例）。`GET /api/connectors/routes` 保留 `routes` 与 `available`，新增 `instances`（每能力可用实例：connectorId、目标值、名称、适配器类型、环境、连接器状态、是否默认）；默认实例的目标值仍为适配器类型以兼容既有路由值，非默认实例为 `instance:<id>`。`PUT /api/connectors/routes` 接受三种目标，实例必须属于当前组织且其适配器支持该能力，否则返回 40001 且路由不变。
- **执行语义**：查询、探活与预检按目标实例的不可变配置快照执行；`auto` 按真实适配器优先级使用各适配器的默认实例；显式实例不存在、不属于当前组织、适配器不支持该能力或执行失败均返回可读错误，**不换源、不换实例、不回退其他组织或 Mock**。预检响应的 `target` 新增 `connectorId` 与 `environment`。
- **前端**：连接器页顶部为管理员提供「新增实例」弹窗（实例名称、适配器类型、环境标识、可选配置 JSON），创建成功后刷新连接器列表与路由；路由矩阵的选择器在适配器类型选项之外展示非默认实例（实例名 + 适配器类型 + 环境），选择后仍先走预检弹窗，弹窗展示目标实例名称、ID 与环境；非管理员保持只读。
- **迁移**：已有库执行 `infra/db/migrate-connector-instance.sql`（幂等：加三列 + 按内置名称回填 `adapter_type`，用户自定义实例保持原值）。
- **端到端实测**（2026-12-22，本机控制台 8088 + MySQL 8）：创建第二实例「Loki 预发」（`loki`/`staging`，配置指向不可达端口）→ 路由视图出现 `loki`（默认，value=`loki`）与 `instance:370`（staging）→ 绑定 `logs.search` 到该实例后查询错误只指向实例配置（`无法连接 http://127.0.0.1:19999`），未回退同适配器另一实例；该实例预检 `switchable=false`、`target.connectorId=370`、`environment=staging`；跨组织实例与非法实例 id 均返回 400 + 40001；默认实例预检 `switchable=true`（试查 3 条）→ 切到 `loki` 后查询 `source=loki`、`mock=false`、`matchCount=201`。
- **费用**：0 元（不调用大模型）。

### 连接器页信息架构（connector-catalog-ia）

- **路由矩阵置顶**：连接器页顶部展示当前组织 5 个能力的「数据源路由切换」矩阵，每行含能力中文名 + capability、当前路由选择器（选项展示中文名 + adapterType，保留 `auto`）、源状态标签（`可用 · 真实源` / `未连接 · 真实源` / `模拟源` / `未接入` / `自动选择`）。仅管理员可切换，非管理员只读。
- **连接器目录**：按用户域分类（指标监控、日志、调用链与运行状态、告警、发布与代码、通知、编排），支持关键字搜索（名称/提供方/适配器/描述/能力中文名）与领域筛选 chips（带数量），并按「已连接 / 待接入」分区渲染；领域映射在前端完成，不修改后端 category 枚举与接口。
- **卡片与空态**：卡片展示领域标签、名称、类别、状态徽章、提供方/适配器、描述、中文能力标签与连接/断开/配置按钮；列表为空保留「暂无连接器」与接入引导入口，筛选无结果显示「没有匹配的连接器」与清除筛选。

### Loki 日志后端（本地带 Docker，服务器只读采集器）

- **链路**：实验床 `/opt/cascade-fault-lab/logs/<service>/app.log`（JSON Lines）→ 服务器 Fluent Bit 只读采集（`/logs:ro`，JSON 解析时间戳，`service` 作为 Loki 标签，tail DB + 文件缓冲）→ 服务器 `127.0.0.1:3100`（SSH 反向隧道 `-R 127.0.0.1:3100:127.0.0.1:13100`，仅服务器 loopback）→ 本机 Docker Loki `127.0.0.1:13100`（容器内 3100，文件系统存储，7 天保留）→ 控制台 `loki` 适配器查询。
- **部署资产**：`infra/logging/`（`docker-compose.yml` + `loki-config.yml` + `collector/` Fluent Bit 配置 + `deploy-collector.ps1`），说明见 `infra/logging/README.md`。隧道保活脚本 `ops-monitoring/tunnel.ps1` 已同时维护 Prometheus 正向转发与 Loki 反向转发。
- **适配器 `loki`**：`probe` 请求 `GET {baseUrl}/ready`；`execute` 请求 `GET /loki/api/v1/query_range`，服务标签选择器（可由 `serviceLabel` 改名，`extraSelector` 附加）、多关键字不区分大小写任一命中、默认回看 1 小时、取最新 `limit+1` 条判断截断并按时间正序返回；`tenant` → `X-Scope-OrgID`，`bearerToken` → `Authorization: Bearer`，错误消息对令牌脱敏。
- **调用链 `log-trace`（从 Loki 真实重建）**：不再依赖 `SampleResolver` 与本地样本 `traces.json`。配置 `baseUrl`（默认 `http://127.0.0.1:13100`）/`tenant`/`bearerToken`/`extraSelector`/`job`（默认 `cascade-fault-lab`），`probe` 请求 `/ready`；`execute` 以 `{job="cascade-fault-lab"}` 选择器请求 `GET /loki/api/v1/query_range`，`direction=forward` 按纳秒游标分页（单页 5000 行），最多读取 `trace.maxLines` 行（`config/project.template.json` 的 `trace.maxLines`，默认 20000；触顶返回 `truncated=true` 且溯源标 `partial=true` 与原因）。日志行按 `(traceId, spanId)` 去重取信息最全、过滤 `spanName` 含 `/actuator/` 的 span，按 `traceId` 聚合 `spanCount/durationMs/hasError/services` 与根 span 服务（按耗时倒序）；`traceId` 校验后追加为行过滤 `|= "<traceId>"`，`service` 过滤在重建后按 trace 是否包含该服务执行；`tenant`/`bearerToken` 注入请求头，错误消息对令牌脱敏。
- **切换与回退**：模板默认与默认组织（id=1）的 `logs.search` 均已切到 `loki`，`ssh-log` 保留可显式切回（连接器页或 `PUT /api/connectors/routes`）。显式路由到 `loki` 时若 Loki 不可达返回可读错误，不静默换源；服务器 IP 变更后需同步更新 `datasources.*.sshTarget`、模板与 `ops-monitoring/tunnel.ps1`，已有组织的 `ssh-log` 连接器配置需在连接器页或接口更新。
- **既有库迁移与回退命令**：已有库先执行 `infra/db/migrate-connector-route.sql`（幂等）；其他尚未切换的组织可在连接器页把 `logs.search` 切到 `loki`，或执行幂等 SQL：

```sql
INSERT INTO connector_route (org_id, capability, adapter_type, updated_at)
VALUES (1, 'logs.search', 'loki', NOW())
ON DUPLICATE KEY UPDATE adapter_type='loki', updated_at=NOW();
```

回退时将 `adapter_type` 改为 `ssh-log`（或界面切回），并把 `ssh-log` 连接器配置的 `sshTarget` 更新为当前服务器地址。
- **费用**：0 元（不调用大模型）。

### 路由切换预检与试查对比（route-switch-preflight）

- **只读预检接口**：`POST /api/connectors/routes/preflight`（`@RequireRole({"admin"})`），请求体 `{ capability, source, service?, metric?, keywords?, limit? }`：
  - 示例字段均可选，缺省 `service=product-service`、`metrics.query` 缺省 `metric=process_cpu_usage`、`limit=3`（夹紧 1..10），`keywords` 去空去重，不携带事故上下文/时间窗；
  - 响应 `data` 包含 `capability / currentSource / targetSource`、`target`（适配器类型/名称/提供方/连接器状态/Mock/是否已配置）、`targetProbe`（available/error/elapsedMs）、`current` 与 `candidate` 试查摘要（routeSource/source/mock/ok/error/itemCount/matchCount/truncated/durationMs）、`sample`、`switchable`、`blockingReason`；不返回任何连接器配置值或密钥；
  - 判定优先级：目标未配置 → 探活失败 → 试查失败；目标已配置、探测可用且试查无错误才 `switchable=true`（Mock 适配器按其自身探活/Mock 结果判定）；显式目标按目标源解析适配器，`auto` 按试查实际命中的适配器解析；
  - 全程只读：只调用 `probe`/`execute`，不写 `connector_route` 与 `connector`；非法能力/适配器返回 40001，非管理员 40301；既有显式路由失败不回退语义不变。
- **前端预检弹窗**：管理员在路由矩阵选择新路由后不再立即 PUT，先展示「数据源切换预检」弹窗：目标适配器状态/配置状态/探测结果、同一示例请求的当前与目标试查对比表（数据源、结果、条目数、命中数、截断、耗时、错误）、阻断原因与示例参数；仅预检通过时启用「确认切换」，失败/阻断/响应形状异常展示可读错误与「重试预检」，取消或关闭保持原路由；确认后 PUT 失败保持弹窗与原路由并显示失败原因；store 移除异常响应时的本地乐观覆盖，只有合法 `RoutesView` 才更新本地路由。
- **端到端实测**（2026-12-22，默认组织 id=1）：
  - 成功：`logs.search` 当前 `loki` → 目标 `ssh-log`，目标探测 available、当前/目标试查均成功（itemCount 3/3），`switchable=true`；预检前后路由与连接器列表哈希一致；非法能力/适配器返回 HTTP 400 + 40001；
  - 阻断：停止 `ops-loki` 后目标 `loki` 探测失败、`switchable=false`、`blockingReason` 为 `目标连接器探测失败: Loki 不可达: 无法连接 http://127.0.0.1:13100（Loki 未启动或隧道未建立）`，原路由不变；恢复容器后 `/ready` 返回 200。
- **费用**：0 元（不调用大模型）。

### 诊断输入契约收敛（diagnosis-input-contract）

- **事故时间窗注入与溯源**：工具网关保留模型显式 `start/end`（`timeRangeSource=model`）；缺失时按 `X-Incident-Id` 对应事故的 `started_at/resolved_at` 注入 `[started_at-preMargin, min(resolved_at 或当前时间, started_at+maxWindow)+postMargin]`（`timeRangeSource=incident`），仅作用于 `metrics.query`/`logs.search`/`trace.query`/`alerts.query`，`service.state`/`deploy.history`/`service.topology` 不注入（`timeRangeSource=default`）。溯源新增 `timeRangeSource/requestedWindow/effectiveWindow/windowClamped/clampReason/notObtained/notObtainedReason`；超出 `maxWindow` 标 `windowClamped=true`、`clampReason=max_window`。
- **时间解析与保留期**：`start/end` 统一支持带偏移 ISO-8601（`Z`/`+08:00`）并归一为服务器本地时间，非法格式、`start>end` 或晚于当前超过 60 秒返回 HTTP 400 且不发起查询；查询生效窗口结束时间早于数据源保留期起点时返回 `notObtained=true`、`notObtainedReason=retention_exceeded` 与可读说明，不调用适配器、不返回伪造数据。
- **告警结构化与组织隔离**：`AlertPayloadParser` 遍历 Alertmanager 聚合 `alerts[]` 并从 `labels/annotations` 提取 `metric/value/threshold/scale/startsAt/endsAt` 等字段（`value=原始值×scale`、`threshold` 不乘 `scale`、`endsAt` 零值或早于 `startsAt` 视为空），扁平格式兼容；`DiagnosisRunService` 按「告警名+服务名 → 告警名 → 第一条」写入结构化负载；Python `render_alerts` 按结构化字段渲染。告警查询、同簇告警与告警漏斗按组织过滤，跨组织不可见。
- **调用链从 Loki 重建**：`log-trace` 改为经 `query_range` 游标分页读取 Loki 日志重建调用链（`trace.maxLines` 默认 20000，触顶标截断与 `partial`），不读取样本 `traces.json`；配置 schema 补齐 `baseUrl/tenant/bearerToken/extraSelector`，`docker-state/docker-deploy` 的 SSH 目标支持 `capture.sshTarget` 回退。
- **输出契约清理**：删除骨架 Mock 适配器与 `TraceTopologyService`，`TopologyView` 与前端移除 `sampleDir`；Python 工具层原样透传新增溯源与未获取标注，证据账本定位优先 `effectiveWindow`，`notObtained=true` 的观察记为 `not_obtained` 立场并保留原因。
- **端到端实测**（2026-12-24，本地 Loki 13100 + SSH 隧道 19090 + 控制台 8088）：新建事故 9011 后经工具网关实测 `get_trace` 从 Loki 重建 4 条 trace（`spanCount=2`、根服务 `gateway-service`、`mock=false`、`timeRangeSource=incident`）；`query_metrics`/`query_logs`/`query_alerts` 均注入事故时间窗并返回新溯源字段；`get_topology` 保留 `timeRangeSource=default`（不注入）；事故 9009 长窗口被截断（`windowClamped=true`、`clampReason=max_window`）；超保留期查询返回 `notObtained=true`、`retention_exceeded`；倒置/未来时间返回 400；组织 2 告警不进入组织 1 查询结果；新注册组织路由与连接器列表不含骨架 Mock 适配器。
- **费用**：0 元（不调用大模型）。完整命令与结果见归档 `openspec/changes/archive/2026-12-24-diagnosis-input-contract/VERIFICATION.md`。

### 实时日志缺口与边界

- **旧缺口**：取证采集只落 `metrics.csv / traces.json / docker_stats.csv / experiment.log`，原始日志留在服务器；本地 `logfile` 读到的可能是旧样本，实时事故会“案发现场不是最新”。
- **当前填法**：默认由 `loki` 经服务器只读 Fluent Bit 采集器 + SSH 反向隧道落本机 Loki，诊断内 `query_logs` 走 Loki 集中检索；`ssh-log` 保留为按需只读 SSH 的显式回退源；服务器 IP 或路径变更只需改配置、连接器配置与路由。
- **真实边界**：依赖 SSH 可达（命令失败/超时 15 秒返回可读错误，不静默回退旧本地日志）；无集中索引，单次只查当前目录 `.log` 且最多 2000/3000 行尾部；调用链已改为由 `log-trace` 从 Loki 日志重建（见上节 Loki 章节），不再以事故取证样本 `traces.json` 为准；窗口内无日志时返回 0 条并在溯源中给出查询条件。现已新增 `loki` 适配器与本地 Loki 采集链路（见上节），`ssh-log` 保留为实时回退；生产环境可在同一路由机制下接入托管 Loki/ELK 并切换，无需改诊断工具与业务代码。

> **服务器 IP 会变**：阿里云实例停机再启动通常重分配公网 IP。当前地址 `118.31.111.236`（2026-12-22 确认可达）。地址变更后需要同步更新 `config/project.template.json`（本机 `user.project.json` 可覆盖）与 `ops-monitoring/tunnel.ps1` 的 `$sshTarget`，否则隧道与远程取证全部失效。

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
| GET | `/api/connectors` | 连接器卡片列表（含显式 `adapterType` 与 `environment`） |
| POST | `/api/connectors` | 创建连接器实例（同适配器类型可多实例；管理员） |
| GET | `/api/connectors/{id}` | 连接器详情 |
| PUT | `/api/connectors/{id}/config` | 保存连接器配置（非法 JSON 返回 40001） |
| POST | `/api/connectors/{id}/connect` | 连接（触发真实连通性探测并回写状态） |
| POST | `/api/connectors/{id}/disconnect` | 断开 |
| GET | `/api/connectors/routes` | 当前能力路由、可选适配器与可选实例（`instances`） |
| PUT | `/api/connectors/routes` | 运行时切换能力路由（适配器类型或 auto；非法返回 40001） |
| POST | `/api/connectors/routes/preflight` | 路由切换预检（只读：目标探活 + 当前/目标试查对比；管理员） |
| POST | `/api/connectors/metrics/query` | 指标时序查询 |
| POST | `/api/connectors/logs/search` | 日志关键字检索 |
| GET | `/api/onboarding` | 首次引导状态（按当前组织只读汇总连接器与拓扑就绪情况） |
| GET | `/api/service-catalog` | 服务目录（受管拓扑 active 节点派生 + 标签映射摘要 + 来源版本） |
| GET | `/api/service-catalog/services/{name}/mappings` | 某服务的全部标签映射 |
| POST | `/api/service-catalog/mappings` | 保存标签映射（upsert；admin/editor） |
| DELETE | `/api/service-catalog/mappings/{id}` | 删除标签映射（admin；跨组织按不存在处理） |
| GET | `/api/incidents/{id}/report` | 最新诊断报告（含证据、排除项、未获取项、来源标注） |
| GET | `/api/incidents/{id}/steps` | 调查步骤时间线（按轮次，含 `origin` 来源：agent / reconstructed） |
| POST | `/api/incidents/{id}/review` | 提交人工复核（`accepted` 采纳 / `deviated` 有偏差 + 备注），返回更新后的事故 |
| GET | `/api/incidents/{id}/evidence` | 证据账本（扁平列表，每条带 support / rule_out / not_obtained 立场） |
| GET | `/api/incidents/{id}/topology` | 事故服务拓扑（受管拓扑版本 + 根因/下游/告警叠加；含版本号、来源与生效时间） |
| GET | `/api/incidents/{id}/funnel` | 告警漏斗（同簇 ±5 分钟 → 剥离次生 → 根因候选 → 待核查，含数量守恒） |
| GET | `/api/topology/current` | 当前受管拓扑版本（节点与边）与最近一次部署同步状态 |
| PUT | `/api/topology/current` | 人工保存拓扑草稿（生成 source=manual 新版本；非法输入返回 40001） |
| GET | `/api/topology/versions` | 拓扑历史版本倒序（含节点与边） |
| POST | `/api/topology/sync` | 手动同步服务器部署（只读 SSH 发现容器）；失败返回 400 + 可读消息 |
| POST | `/api/topology/versions/{id}/rollback` | 回滚到指定历史版本（复制生成 source=rollback 新版本） |
| POST | `/api/topology/candidates` | 导入外部候选拓扑（admin/editor），返回候选与与当前版本的差异；非法输入返回 40001 |
| GET | `/api/topology/candidates?status=` | 候选列表（可过滤 pending/applied/discarded，创建时间倒序） |
| GET | `/api/topology/candidates/{id}` | 候选详情（差异按当前最新版本重算） |
| POST | `/api/topology/candidates/{id}/confirm` | 确认应用候选（按组开关 + 排除清单），生成 source=candidate 新版本 |
| POST | `/api/topology/candidates/{id}/discard` | 丢弃待确认候选（终态不可再确认） |
| GET | `/api/notifications?incidentId=` | 通知记录（倒序；不传 incidentId 返回全部） |
| GET | `/api/samples` | 评测样本列表（五件套完整性、事件窗口；只返回元数据，不返回 label 根因） |

## 诊断产物与取证视图（M2.5）

M2.5 是插入的自定义里程碑（不属于 Aurora 规格的 M0–M6），目的是在 M3 之前把旧原型的视觉资产与真实历史诊断数据搬进新工程，避免 M4 才发现要重做前端。

### 后端落库结构

| 表 | 用途 |
| --- | --- |
| `diagnosis_report` | 诊断报告（结论、置信度、根因服务、故障类型、证据 JSON、排除项 JSON、未获取项 JSON、模型、费用、来源标注） |
| `diagnosis_step` | 调查步骤时间线，`origin` 区分 `agent`（真实工具调用）与 `reconstructed`（由报告还原） |
| `evidence` | 支持性证据（每条带 `supports` 立场）；排除项与未获取项随报告 JSON 列存储，查询时再装配 |

### 取证视图口径

- **服务拓扑**：改为控制面持久化的受管服务拓扑（见下一节「受管服务拓扑」），按事故开始时间选择生效版本，样本 `traces.json` 不再作为拓扑可用性的先决条件；拓扑接口保留的 `spanCount` / `selfDurationMs` 等调用统计字段当前恒为 0，响应不含本地样本目录字段 `sampleDir`，也不依赖样本 `traces.json`。节点状态分 `root` / `affected` / `suspect` / `healthy`，其中「受影响」= 根因在受管拓扑上的直接下游。
- **告警漏斗**：同簇告警（事件窗口 ±5 分钟）→ 根因服务在受管拓扑上的直接下游判次生剥离 → 根因服务的多条告警合并计 1 个候选 → 其余待核查。**数量守恒**：原始 = 剥离 + 候选 + 待核查。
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

## 受管服务拓扑（service-topology）

拓扑不再是“某次事故恰好有 traces.json 样本才有”的临时视图，而是控制面持久化的受管状态，参考 Backstage Software Catalog 的实体关系模型裁剪为「服务节点 + 依赖边 + 不可变版本快照」，不引入 Backstage/Istio/SkyWalking 等重型组件，也不在服务器新增常驻组件。

### 数据模型与版本

- 表：`topology_version`（`version_no / effective_from / source / note / created_at`）、`topology_node`（`service_name / display_name / kind / source / locked / active / first_seen_at / last_seen_at`）、`topology_edge`（`from_service / to_service / source / locked`）、`topology_sync_state`（单行，记录最近一次同步尝试/成功时间、状态与消息）。
- 版本不可变：人工保存（`manual`）、部署同步有变化（`deploy_sync`）、回滚（`rollback`）均复制并写入新版本；节点颜色/健康状态（`root/affected/suspect/healthy`）不落库，按事故报告与告警实时叠加。
- 首次启动（非 test profile 的 `TopologyBootstrap`）在无任何版本时写入版本 1（`source=seed`）：`gateway/user/product/order/payment/notify-service` 6 个业务节点与 7 条已知依赖边（gateway→user/product/order，order→product/payment/notify，payment→product）。
- 事故按 `startedAt` 取 `effectiveFrom <= startedAt` 的最新版本；事故早于所有版本时取最早版本，避免历史事故（如 #9007）无拓扑。
- 人工保存校验：至少一个节点、服务名匹配 `[A-Za-z0-9._-]{1,128}` 且唯一、边端点必须存在、禁止自环与重复边、`kind ∈ business|middleware|external`；非法输入返回 400/40001 且不生成版本。旧节点/边的 `source`、`firstSeenAt`、`lastSeenAt` 按同名项继承，新节点/边记 `manual`。

### 服务器部署同步（只读 SSH，控制面发起）

配置位于 `config/project.template.json` 的 `topology.discovery`：

```json
"topology": {
  "discovery": {
    "enabled": true,
    "sshTarget": "root@118.31.111.236",
    "remoteCommand": "docker ps --format '{{.Names}}'",
    "excludeNames": ["mysql", "redis", "rabbitmq", "prometheus"]
  }
}
```

- `SshDockerDeploymentDiscovery` 用本机 OpenSSH 执行只读命令（`BatchMode=yes`、`ConnectTimeout=6`、`LogLevel=ERROR`、15 秒超时），解析行名并按 `excludeNames` 大小写不敏感过滤；服务器不新增任何组件或文件。
- 合并规则（以最新版本为基线）：发现的新服务加入为 `source=discovered, active=true, locked=false`；已有 `source != manual` 且未锁定的节点若不在发现列表则标记 `active=false`；`manual` 或 `locked=true` 的节点不被自动下线；依赖边全部保留（同步不自动增删边）。仅结构变化时生成 `source=deploy_sync` 新版本，无变化只更新同步状态。
- 触发：`TopologySyncScheduler`（非 test profile）启动 20 秒后首次轮询、之后每 60 秒一次；也可在页面点击「同步服务器部署」调用 `POST /api/topology/sync`。失败记录 `last_status=failed` 与可读消息（手动同步返回 400），不影响拓扑读取、事故详情与诊断。
- 服务器 IP 变更时更新 `topology.discovery.sshTarget`。

### 前端「服务拓扑」页

- 路由 `/topology`，侧栏「服务拓扑」：展示当前版本（版本号、来源、生效时间、创建时间、备注、规模）与部署同步状态（成功/失败/最近尝试/最近成功/消息）。
- 节点表格支持新增/删除、显示名、类型、锁定、启用；边表格支持新增/删除与端点编辑；可填写版本备注后「保存为新版本」。
- 历史版本表支持「恢复此版本」（回滚生成新版本）；覆盖骨架加载态、空态、错误态与重试。
- 事故详情页 `TopologyPanel` 展示受管版本徽标与版本信息；无调用链统计时节点副标题展示节点类型（业务服务/中间件/外部依赖），边 tooltip 展示来源（种子/人工/遥测）；不可用时给出原因并指向服务拓扑页。

### 本机实测（2026-12-19）

- 本地 MySQL 执行 `init.sql` 建出 4 张拓扑表；重启控制台后日志：`受管拓扑就绪: 版本 v1 (source=seed)，节点 6 个，边 7 条`。
- `GET /api/incidents/9007/topology`（无 traces 样本）返回 `available=true`、`versionNo=1`、`versionSource=seed`、6 节点 7 边，product-service 因告警线索标为 `suspect`。
- `POST /api/topology/sync` 真实 SSH 发现 6 个业务服务（过滤 mysql/redis/rabbitmq/prometheus），结果 `changed=false`、`部署无结构变化（发现 6 个服务）`；定时轮询随后每 60 秒刷新同步时间。
- 人工保存（PUT）生成 v2（`manual`），回滚到 v1 生成 v3（`rollback`，6 节点 7 边）；历史列表 v3/v2/v1 正确；告警漏斗数量守恒。
- 浏览器实测服务拓扑页 6 节点 / 7 边 / 3 历史版本，事故 9007 显示 `v1 · 初始种子`，无 console 报错与横向溢出。全程未调用真实 LLM，费用 0 元。

## 实时取证（realtime-incident-capture）

告警触发**新建事故**（首条 firing 告警）后，控制台异步在数据面执行 `scripts/capture_window.sh` 抓取事件窗口的 `metrics.csv / docker_stats.csv / traces.json`，再 `scp -r` 回控制面样本根，供离线样本、评测与 `SampleResolver` 按事故时间命中（`log-trace` 调用链已改由 Loki 重建，不读取样本 `traces.json`）。

- **触发条件**：只在新建事故的首条 firing 告警触发；同指纹重复告警、同服务合并告警、resolved 告警均不触发。取证失败只记日志，不阻断告警入库与事故创建。
- **事件窗口**：`start = 事故 started_at - preMarginSeconds`（默认 30），`end = now + postMarginSeconds`（默认 30，上限 `maxLiveTailSeconds` 60）；目录名 `incident_<start yyyyMMdd_HHmmss>`，与 `SampleResolver` 的目录名时间口径一致。
- **时间归一化**：告警 `startsAt`（Alertmanager 为 UTC，如 `2026-12-22T00:57:07.488Z`）与样本 `label.json` 的带偏移时间都按系统时区换算成本地时间后落库/比较；事故 `started_at` 与取证目录名、事件窗口使用同一时间基准。
- **配置**（`config/project.template.json` 的 `capture` 段，`user.project.json` 可覆盖）：

```json
"capture": {
  "enabled": false,
  "sshTarget": "",
  "remoteRoot": "/opt/cascade-fault-lab",
  "localRoot": "",
  "intervalSeconds": 5,
  "preMarginSeconds": 30,
  "postMarginSeconds": 30,
  "maxLiveTailSeconds": 60,
  "timeoutSeconds": 120
}
```

  `sshTarget` 未配时按回退链 `datasources.docker.sshTarget` → `topology.discovery.sshTarget` → `capture.sshTarget` 取值；`localRoot` 未配时回退 `agentops.samples.root`（默认 `server-data-live`）。
- **实测**（2026-12-24）：发一条 UTC `startsAt=2026-12-23T16:28:01Z` 的 firing 告警 → 新建事故 `started_at=2026-12-24 00:28:01`（东八区）→ 异步取证成功 `incident_20261224_002731` → 样本落 `server-data-live`，`get_trace` 走 Loki 日志重建调用链（无压测时 0 条属预期）。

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
| POST | `/api/agent/tools/{tool}` | Agent 工具网关：`query_metrics` / `query_logs` / `get_trace` / `get_service_state` / `get_deploy_history` / `query_alerts` / `get_topology` → 连接器能力查询，保留 `mock` 标注、`provenance` 溯源（含时间窗来源/请求窗口/生效窗口/截断）与 `notObtained`/`notObtainedReason`；请求头 `X-Incident-Id` 解析组织并注入事故时间窗（仅 `metrics.query`/`logs.search`/`trace.query`/`alerts.query`）；非法/倒置/未来时间返回 400 |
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
| `get_service_state` | 容器事实与 Prometheus 窗口指标（经 Java 工具网关 `docker-state` 适配器） | 摘要化 `serviceStates`（状态、重启次数、CPU/内存），`mock=false`，指标不可用时保留 `partial` 原因 |
| `get_trace` | Loki 日志重建（经 Java 工具网关 `log-trace` 适配器） | 透传 `traceId`/`service`/`start`/`end`，摘要化 `traces`（span 数、耗时、是否含错误、根 span 服务），`mock=false` |
| `get_deploy_history` | 只读 SSH `docker inspect`（经 Java 工具网关 `docker-deploy` 适配器） | 摘要化 `deployments`（服务、版本、变更时间、摘要），`mock=false` |
| `query_alerts` | 组织内告警历史 DB（经 Java 工具网关 `alert-history` 适配器） | 摘要化 `alerts`（指纹/告警名/服务/级别/状态），`mock=false`，只返回当前组织数据 |
| `get_topology` | 受管服务拓扑（经 Java 工具网关 `service-topology` 适配器） | 摘要化 `topology` 节点与边，`mock=false`，不注入事故时间窗 |

> **5 个工具全部走 `POST /api/agent/tools/{tool}` 同一条链路**：Python 只负责 schema、摘要与账本，数据访问与 `mock` 标注由 Java 连接器适配器负责；换源时只需替换/新增 Java 适配器，agent 侧无感知。

### 输出契约

`verdict ∈ {likely, possible, unlikely, abstain}`；`confidence ∈ {strong, moderate, weak}`；
`fault_type ∈ {cpu, memory, network, mq, slow_sql, disk, exception}`（旧口径 `oomkilled/net_loss/net_delay/mem/mq_block` 归一化到上面集合）。
非法 JSON 或非法枚举降级 `abstain` 并在报告 explanation 说明原因。

### 标签隔离

上下文只由事故字段、原始告警与工具观察拼装；发起第一次模型调用前对**外部上下文**（不含我们自己的 system 提示词）做泄漏词自检（`label.json` / `root_cause_type` / 注入参数等），命中即拒绝发起模型调用。

### 时间上下文

系统提示词在 `SYSTEM_PROMPT` 之后追加服务端当前时间、事故开始/结束时间与事故生效时间窗（与工具网关同口径：`[started_at - preMargin, min(resolved_at 或当前时间, started_at + maxWindow) + postMargin]`，超 `maxWindow` 标 `max_window` 截断），并约定：调用 `query_metrics` / `query_logs` / `get_trace` 时把 `start/end` 留空（不传），由后端按事故时间窗注入；`query_alerts` 无需传时间；不要自行猜测当前时间或事故日期，需要窗口外时段时才显式传且不得晚于当前时间 60 秒以上。诊断负载的事故对象新增 `resolved_at`（未解决为 `null`）。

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
- **工具链路**：`get_service_state` / `get_trace` / `get_deploy_history` / `query_alerts` / `get_topology` 全部经 Java 工具网关调用，7 个工具同一条链路，工具观察统一保留 `provenance` 溯源与 `notObtained`/`notObtainedReason` 未获取标注；已无 Mock 占位兜底。
- **诊断入口（前端补全）**：事故详情页在事故状态为 `NEW` / `TRIAGED` 时显示「开始诊断」按钮，点击以 `method=agent` 调用 `POST /api/incidents/{id}/diagnoses`；`INVESTIGATING` 期间显示禁用的「诊断中…」与进度提示，并每 3 秒静默轮询事故详情与取证数据（报告/证据/拓扑/漏斗/步骤），到达 `COMPLETED` / `FAILED` 后自动停止；Python 不可达返回 `status=FAILED` 任务时直接展示 `error`。终态事故不提供重复提交入口（后端状态机拒绝）。

## 通知与评测（M5）

### 通知（告警 → 飞书卡片 → 通知记录）

- **触发点**：告警接入创建**新事故**且告警为 firing 时触发一次通知；同指纹/同服务合并到已有事故、resolved 告警均不重复通知。
- **渠道优先级**：飞书自建应用（appId + appSecret + chatId 齐全）→ 飞书自定义机器人 Webhook → mock；一次通知只走一个渠道，自建应用失败不会回退 Webhook。
- **飞书自建应用（推荐，群聊 + @ 负责人）**：配置环境变量 `FEISHU_APP_ID` / `FEISHU_APP_SECRET` / `FEISHU_CHAT_ID`，或 `config/user.project.json`（gitignore）中的 `notify.feishu.appId` / `appSecret` / `chatId`（环境变量优先；空值与含「在这里填」的占位符视为未配置）。发送流程：POST `/auth/v3/tenant_access_token/internal` 换票并缓存（按 `expire` 提前 300 秒刷新）→ POST `/im/v1/messages?receive_id_type=chat_id`，body 为 `{receive_id, msg_type:"interactive", content:"<卡片 JSON 字符串>"}`。自建应用需开启机器人能力、被拉入目标群并具备以应用身份发消息权限（如 `im:message:send_as_bot`）。`chat_id` 可在飞书开放平台或 nami-study 的 `list_chats` 获取。
- **群聊 @ 负责人**：`notify.feishu.owners` 按服务名映射 open_id 数组，未命中或为空时回退 `notify.feishu.oncallOpenIds`；卡片 lark_md 正文前追加 `<at id=ou_xxx></at> 请关注本次告警`，未配置任何 open_id 时不 @ 任何人。open_id 可在飞书开放平台/群成员接口或机器人事件日志中获取。
- **配置示例（`config/user.project.json`，勿提交密钥）**：`notify.feishu` 支持 `appId` / `appSecret` / `chatId` / `oncallOpenIds` / `owners`，例如 `owners: {"product-service": ["ou_xxx"]}`、`oncallOpenIds: ["ou_xxx"]`。模板只保留空占位，密钥建议放环境变量。
- **飞书 Webhook（兼容保留）**：`notify.feishuWebhook` 非空且未启用完整自建应用时，真实 POST 飞书交互卡片，标题 `Investigation Started`，正文含告警标题、来源、严重度、服务、开始时间、状态，附「查看事故」按钮（`server.frontendBaseUrl` + `/incidents/{id}`）。
- **状态落库**：发送成功记 `channel=feishu, status=sent`；HTTP 失败、飞书返回码非 0、换票失败或异常记 `status=failed`（异常吞掉并 warn，不影响告警入库）。自建应用接收方记 `feishu-chat:{chatId}`，Webhook 记 `feishu-webhook`。
- **未配置任何渠道（诚实降级）**：不发起任何网络请求，记录 `channel=mock, receiver=mock, status=mock`，不伪装为已发送。
- **密钥边界**：Webhook 地址、应用密钥与 `tenant_access_token` 只从配置/环境变量读取，不写入数据库、日志、接口响应或测试夹具。
- **查询与页面**：`GET /api/notifications?incidentId=` 返回统一信封 `{notifications}`；前端「通知记录」页展示状态/渠道标签、标题、事故跳转、接收方与尝试时间，mock 记录显式提示「未真实发送」与顶部 Mock 横幅，覆盖加载态、空态、错误态。

### 评测框架（`agentops_agent.eval`）

- **样本五件套**：`metrics.csv` / `traces.json` / `docker_stats.csv` / `experiment.log` / `label.json`，缺任一文件视为不完整样本并排除出评测。
- **事件窗口**：优先使用 `label.json` 的 `inject_time` / `recover_time`（`[inject - 2min, recover + 2min]` 命中，窗口内距离为 0），无窗口时回退解析 `incident_*` / `exp_*` 目录名时间戳，容差 2 分钟。Java `SampleResolver` 与 Python `sample_loader` 口径一致。
- **标签隔离**：规则基线与上下文构建不读取 `label.json`；`scoring.load_label` 是唯一读取点，只在结论生成后用于打分，并套用 `label_fixes.json` 修正表（不改原文件）。`GET /api/samples` 只返回名称/根目录/完整性/缺失文件/事件窗口，不返回根因标注。
- **三路方法**：`rule`（确定性阈值，免费，默认）、`llm`（单轮中性提示词 + 观测上下文，无工具）、`agent`（复用 `run_loop` 与 5 个工具协议，经 `OfflineSampleGateway` 从五件套读数；样本无部署数据时 `get_deploy_history` 保留 `mock=true`）。输出契约与诊断链路一致；弃权、高置信、误诊、证据数、费用、耗时统一打分。
- **预算守卫**：指定 `llm` / `agent` 必须带 `--budget-yuan`；运行前打印「样本数 × 运行次数 × 单次预估（llm 0.03 元 / agent 0.08 元）≈ 预估费用」与上限，预估超限直接拒绝且不写产物；运行中累计费用达到上限即停止并把剩余样本记入 `skipped`。
- **产物**：指定 `--out-dir` 输出 `summary.json` / `summary.md` / `per_sample.json` / `per_sample.csv`（UTF-8 BOM，便于 Excel 打开）。

```powershell
# 免费规则路（不调用真实模型，默认方法）
Set-Location 'D:/graduation thesis/agentops/apps/agent'
uv run python -m agentops_agent.eval.runner `
  --samples-root 'D:/graduation thesis/server-data-1217' `
  --methods rule `
  --out-dir 'D:/graduation thesis/agentops/apps/agent/eval_results/1217_rule'

# 真实模型路（需用户确认预算；先估算上限，超限拒绝）
uv run python -m agentops_agent.eval.runner `
  --samples-root 'D:/graduation thesis/server-data-1217' `
  --methods rule,llm,agent --runs 1 --budget-yuan 3.0 --out-dir eval_results/1217_three_way
```

> **本机实测（2026-12-19，免费规则路）**：`server-data-1217` 12 个完整样本，产物在 `apps/agent/eval_results/1217_rule`（见 `summary.md`）。结果：服务 / 类型 / 同时命中均为 **83.3%（10/12）**，弃权率 25%（3/12，其中普通样本 2 个弃权 + 1 个对照样本正确弃权），高置信错误率 **0%**，误诊率 **0%**，证据数均值 1.0，费用 0 元，平均耗时 108.8ms；普通样本 9/11 与旧口径一致。
>
> **本轮未调用真实 DeepSeek**：`llm` / `agent` 两路只在单元测试中用假 client 验证，真实三路评测待用户确认预算后单独执行。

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
已完成：`m5-notification-eval`（M5 通知 + 评测框架接入，规格发布 `notification-delivery` 与 `evaluation-framework`）。
已完成：`frontend-diagnosis-entry`（前端补全事故详情页「开始诊断」入口、诊断中轮询与失败反馈；规格 `diagnosis-orchestration` 增补前端要求）。
已完成：`feishu-app-notification`（飞书自建应用群聊卡片与负责人 @ 提醒，规格 `notification-delivery` 更新）。
已完成：`managed-service-topology`（受管服务拓扑版本/节点/边/部署同步与管理页，规格发布 `service-topology` 并更新 `incident-forensics`）。
已完成：`real-datasource-adapters`（调用链/服务状态/部署历史/实时日志真实适配器 + 数据源路由切换，规格更新 `connector-registry` / `datasource-query` / `agent-tool-loop`）。
已完成：`organization-auth`（用户注册登录、组织与成员、admin/editor/viewer 三级角色、组织隔离与基础配额，规格 `organization-auth`）。
已完成：`org-invitations-onboarding`（组织邀请表与接口、邀请码/邀请链接加入、注册页创建/加入二选一、组织成员页邀请管理、新组织初始化与拓扑懒初始化修复，规格 `org-invitations` 并更新 `organization-auth`）。
已完成：`connector-runtime-context`（适配器无状态化、不可变 `ConnectorContext`、按组织持久化路由与并发隔离测试，规格更新 `connector-registry` / `datasource-query`）。
已完成：`connector-onboarding-forms`（连接器配置 schema 表单、首次引导页与连接器空状态引导、多源路由切换界面，规格更新 `connector-registry` 并新增 `workspace-onboarding`）。
已完成：`route-switch-preflight`（路由切换只读预检接口、当前/目标试查对比、前端预检弹窗与失败保持原路由，规格更新 `connector-registry`）。
已完成：`diagnosis-input-contract`（事故时间窗注入与溯源/保留期、告警结构化与组织隔离、调用链从 Loki 重建、删除骨架 Mock 适配器与 `sampleDir`、Python 透传与账本，规格更新 7 项）。
已完成：`agent-time-context`（系统提示词注入服务端当前时间与事故生效时间窗、时间参数留空约定、诊断负载补 `resolved_at`，规格更新 `agent-tool-loop` / `diagnosis-orchestration`）。
已完成：`alert-resolve-semantics`（告警恢复只写 `resolved_at` 不改诊断状态、resolved 告警不新建幽灵事故并收口到已有事故，规格更新 `alert-ingestion` / `incident-lifecycle`）。
已完成：`agent-metric-summary`（指标查询摘要按序列幅度降序稳定保留前 5 条并返回 `omittedSeriesCount`，避免全零序列截断高延迟序列，规格更新 `agent-tool-loop`）。
已完成：`alert-dedupe-evidence-scope`（同服务去重时间窗 `alert.dedupeWindowSeconds` 默认 120 秒 + 按服务并发互斥；告警历史查询按事故过滤，避免证据跨事故引用，规格更新 `alert-ingestion` / `incident-forensics`）。
已完成：`agent-runtime-contract`（`submit_conclusion` 终端提交与校验重试、最后一轮禁用工具强制提交、连续空/错 3/5 轮提醒、诊断 SOP/轮次预算、requestedWindow、告警摘要字段与 400 引导、弃权报告从账本抢救证据，`agent.maxRounds` 默认 8，规格更新 `agent-tool-loop` / `diagnosis-orchestration`）。
已完成：`eval-granularity`（输出契约保留 `raw_fault_type`；评测区分 schema 粒度 `network` 与 lab 子类型粒度 `net_delay/net_loss`；按告警服务与根因关系分 simple/cascade/unknown/control 并输出 `by_relation`；`summary.json/md` 与 CSV 标注粒度，规格更新 `evaluation-framework`）。
已完成：`fault-evidence-observability`（容器 cgroup 内存/shmem/limit 指标、service.state 窗口峰值/相对基线与容器内存证据、CPU 规则校准 0.35 与 ServiceMemoryHigh 32MiB、外置压测客户端与 2 核 4G 控制组/实验设计约束；规格更新 `datasource-query` / `diagnosis-orchestration` / `agent-tool-loop` / `evaluation-framework`）。
当前 change：无。

## 真实故障注入 E2E（2026-12-24）

- 在服务器对 `gateway-service` 注入 400ms 网络延迟（`EXP-20261224-191505-net_delay`），L2 压测 120s；本地 Prometheus 规则 `ServiceP95LatencyHigh` / `ServiceAvgLatencyHigh` firing → Alertmanager webhook 建事故 9017/9018 → 自动取证 `incident_20261224_191507` → 诊断。
- 告警恢复后事故 9018 保持 `NEW` 并记录恢复时间（不再被置为 `COMPLETED`）；已终态事故 9017 收到 resolved 收口到原事故，事故总数不变（无幽灵事故）。
- 真实诊断（deepseek-flash）：事故 9018 / 报告 9209，`likely` / `moderate`，根因 `gateway-service` / `network`，费用 0.022203 元，耗时 22.0s，13 步 / 23 条证据；首次事故 9017 因指标摘要截断弃权（0.020204 元，见 `agent-metric-summary`），两次合计 0.042407 元。
- 页面与截图留证：`D:/graduation thesis/e2e_evidence_20261224/`（概览、诊断结论、步骤时间线 + README）。
- 已知问题（未修）：同一服务多条规则同时触发时，并发 webhook 可能各建一条同源事故（本轮 9017/9018）；后续改为按服务/时间窗合并或加唯一约束。

## 认证与组织（organization-auth）

- **注册/登录**：`POST /api/auth/register`、`POST /api/auth/login`、`POST /api/auth/logout`、`GET /api/auth/me`。密码 BCrypt 哈希；登录签发可撤销的不透明 Bearer token（库中只存 SHA-256，7 天滑动过期，每用户最多 5 个有效会话，登录失败 5 分钟 10 次限流）。
- **组织**：首个注册用户进入默认组织（id=1）并成为 admin，以承接历史数据；后续用户注册自动创建个人组织并成为 admin。`GET/POST /api/orgs`、`GET/POST /api/orgs/{orgId}/members`、`PATCH/DELETE /api/orgs/{orgId}/members/{userId}`；最后一个 admin 不可降级或移除。
- **角色**：`admin`（成员/组织/连接器配置/拓扑回滚 + 全部写）、`editor`（事故/诊断/复核/拓扑编辑/数据查询）、`viewer`（只读）。写接口通过 `@RequireRole` 校验；未认证 40101、越权 40301、超限 42901。
- **隔离**：事故、连接器、拓扑版本按 `org_id` 隔离；告警 webhook 归默认组织；Agent 工具网关按 `X-Incident-Id` 对应事故的组织查询连接器。前端请求统一携带 `Authorization: Bearer` 与 `X-Org-Id`。
- **配额**：`config/project.template.json` 的 `quota.maxConcurrentDiagnosis`（默认 2）与 `quota.dailyBudgetYuan`（默认 5.0）。
- **数据库迁移**：已有库执行 `infra/db/migrate-auth.sql`（幂等）；新库直接使用 `infra/db/init.sql`。

## 组织邀请与注册加入（org-invitations-onboarding）

- **邀请管理**（admin）：`POST/GET /api/orgs/{orgId}/invites`、`DELETE /api/orgs/{orgId}/invites/{inviteId}`。生成时指定角色（默认 viewer）与有效期（默认 7 天），返回 `AOP-XXXX-XXXX` 邀请码与 `/join?code=xxx` 链接；库中只存邀请码 SHA-256，明文只在创建响应返回一次。
- **公开预览**：`GET /api/invites/{code}`（白名单放行）只返回组织名、角色、有效期与是否有效，不泄露成员/事故。
- **接受邀请**：`POST /api/invites/{code}/accept`（需登录）以邀请角色加入（已是成员幂等），并把当前会话组织切到目标组织。
- **注册**：`POST /api/auth/register` 新增可选 `inviteCode`、`orgName`。带邀请码时不创建个人组织，直接以邀请角色加入；不带时创建自己的组织并初始化内置连接器与拓扑种子。
- **拓扑修复**：`ManagedTopologyService.currentView()` 改为可写事务，新组织首次打开拓扑不再 500。
- **前端**：注册页新增「创建新组织 / 加入已有组织」二选一与邀请码预览；新增 `/join` 确认页；组织与成员页新增邀请管理卡片（生成/复制链接/撤销，仅 admin）。
- **数据库迁移**：已有库执行 `infra/db/migrate-invites.sql`（幂等）。


## 故障证据可观测性与 2 核 4G 实验约束（fault-evidence-observability）

- 实验床 `common-lib` 新增 cgroup v2/v1 容器内存读取与 Micrometer Gauge（`process_container_memory_used_bytes` / `shmem_bytes` / `limit_bytes`，缺失/上限为 `max` 时 NaN 不填 0）；修复 Spring 构造注入与 Micrometer 弱引用两个缺陷，6 服务镜像重建并部署，`/actuator/prometheus` 均有真实值。
- Java `service.state` 注入事故时间窗并新增 `cpuWindowPeakPercent` / `cpuPeerMedianPeakPercent` / `cpuRelativeRatio` / `containerMemoryPeakMb` / `containerShmemPeakMb` / `containerMemoryLimitMb`（缺失 null + provenance partial）；Python 提示词与摘要同步消费这些证据。
- 规则：`ServiceCpuHigh` 阈值校准为 0.35，新增 `ServiceMemoryHigh`（容器 shmem > 32MiB，for 20s）；`scripts/collect.sh` 加入三个容器内存指标；旧 `ops-console` 轮询阈值同步。
- 实验设计：压测端外置（`scripts/load_client.py` 经 SSH 隧道 18080），控制组 L3 并发 1 实测 0 告警，设计文档见 `D:/graduation thesis/docs/06-2核4G实验设计.md`。
- 端到端：CPU 注入（product 70%）告警 firing → 事故 9058/9064 → `get_service_state` 峰值 50.98%~54.29%、相对倍数 3.08~3.52 → 实时诊断 `product-service/cpu`（0.019593 元）；memory 注入（60MB tmpfs）告警 firing → 事故 9061 → shmem 60.0MB/limit 380MB → 实时诊断 `product-service/memory`（0.020447 元）。两样本 `assert_injection.py` PASS；矩阵当前仅 cpu/memory simple n=1（初证）。
- 验证报告：`openspec/changes/archive/2026-12-25-fault-evidence-observability/VERIFICATION.md`（归档后路径）。
