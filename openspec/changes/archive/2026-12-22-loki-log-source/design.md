# Design

## Context

- 实验床日志：`/opt/cascade-fault-lab/logs/<service>/app.log`，JSON Lines，字段 `timestamp / level / service / traceId / spanId / parentSpanId / spanName / durationMs / errorType / message / logger / thread`，logback 按 50MB/日轮转、保留 3 天。
- 现有日志适配器：`ssh-log`（默认，按需只读 SSH，`tail -n 2000` / `grep -F ... | tail -n 3000`，Java 侧时间窗过滤）、`logfile`（本地离线样本）。
- 控制面本机 Windows + Docker Desktop；数据面服务器为阿里云 2 核 4G，运行实验床容器，SSH 免密登录已配置；本地到服务器通过 SSH 隧道访问。
- 既有约束「数据面不新增常驻组件」在本变更中由用户明确放开为「允许增加一个极轻量只读采集器」。

## Goals / Non-Goals

**Goals:**
- 控制面本地 Docker 运行 Loki，作为集中日志存储与检索后端；
- 数据面只增加一个轻量采集器（Fluent Bit），只读采集日志文件，不修改业务服务；
- 采集器推送链路经 SSH 反向隧道，不向公网暴露本地或服务器端口；
- 新增 `loki` 真实适配器，复用能力路由，`logs.search` 可从 `ssh-log` 切换到 `loki` 并可切回；
- 查询结果结构与现有日志检索一致，保留最新 limit 条并正确标注截断、错误与来源。

**Non-Goals:**
- 不引入 Grafana 界面、不接入 Alertmanager 告警（告警仍由既有 Prometheus/Alertmanager 负责）；
- 不改变诊断 Agent 的工具名、入参与返回信封；
- 不迁移调用链/指标/部署历史到其他后端；
- 不为 Loki 配置公网域名、TLS 或复杂多租户鉴权（仅支持可选 tenant/bearer 配置字段以兼容生产网关）。

## Decisions

### 1. 本地 Loki（控制面 Docker）

- 在 `infra/logging/` 提供独立 compose 与 `loki-config.yml`，镜像固定版本（如 `grafana/loki:3.5.1`），单机模式、文件系统存储、`auth_enabled: false`、保留期 7 天，宿主端口仅绑定 `127.0.0.1:13100`（映射容器内 3100，避开 Windows 重启后 3003–3102 的 Hyper-V 保留区间），带 `/ready` 健康检查。
- 同时可将该服务并入运行时 `ops-monitoring/docker-compose.yml`，便于与 Prometheus/Alertmanager 一起启停；仓库内 `infra/logging/` 为可复现真相源。

### 2. 服务器轻量采集器：Fluent Bit

- 选择 Fluent Bit（C 实现、常驻内存约十几到几十 MB，生产常用采集器，原生 Loki 输出），优于已进入 EOL 的 Promtail；相比 Grafana Alloy 资源占用更小。
- 以单独容器运行（`mem_limit 96m`），只读挂载 `/opt/cascade-fault-lab/logs:/logs:ro`，不进入业务 compose、不改业务服务日志配置。
- 输入：`tail` 读取 `/logs/*/app.log`，`Path_Key` 记录路径用于提取服务名；JSON 解析器解析 `timestamp` 为事件时间，保留原始 JSON 行作为日志正文；Loki 标签 `job=cascade-fault-lab`、`service=<日志内 service 字段>`。
- 缓冲：启用文件存储（`storage.path /fluent-bit/db`，挂载卷持久化 tail 偏移与待发送缓冲），隧道断开时本地缓冲、恢复后续传，避免丢日志和重复全量扫描。
- 输出：Loki HTTP push，指向 `127.0.0.1:3100/loki/api/v1/push`（经反向隧道到达本机 Loki）。
- 部署：`infra/logging/collector/` 放 `fluent-bit.conf`、`parsers.conf`、`docker-compose.collector.yml` 与 PowerShell 部署脚本（scp 上传 + 远程 `docker compose up -d`）；已于 2026-12-22 部署到服务器 `118.31.111.236` 并留存 `docker logs` 证据。

### 3. 传输：SSH 反向隧道

- 本机 `ssh -N -R 127.0.0.1:3100:127.0.0.1:13100 root@<server>`：服务器 `127.0.0.1:3100` 转发到本机 Loki `127.0.0.1:13100`；由于绑定在服务器 loopback，公网无法访问。
- 本机 Java 控制台直接访问 `http://127.0.0.1:13100` 查询，不走隧道。
- 扩展现有 `ops-monitoring/tunnel.ps1` 保活：同一 SSH 进程同时维护 `-L 19090:127.0.0.1:9090` 与 `-R 127.0.0.1:3100:127.0.0.1:13100`；断线自动重连。
- 风险：本机休眠/隧道断开期间采集器会缓冲；控制面 Loki 未启动时探活失败并给出可读错误，不静默改用旧日志。

### 4. `loki` 连接器适配器

- `TYPE = "loki"`，`PROVIDER = "Loki"`，能力 `logs.search`，真实源，`priority = 5`（低于 `ssh-log` 的 10，`auto` 时优先 Loki）。
- 配置 schema：
  - `baseUrl`（必填，text，默认 `http://127.0.0.1:13100`）
  - `tenant`（可选，text，Loki 多租户 ID，作为 `X-Scope-OrgID` 请求头）
  - `bearerToken`（可选，password/密钥，作为 `Authorization: Bearer ...`）
  - `serviceLabel`（可选，默认 `service`，用于从日志标签映射服务名）
  - `extraSelector`（可选，附加标签选择器，如 `env="prod"`，与主选择器以逗号拼接）
- 探活：`GET {baseUrl}/ready`，200 视为可用，返回耗时；超时/非 200 返回可读错误，错误消息不回显令牌。
- 查询：`GET {baseUrl}/loki/api/v1/query_range`：
  - 服务名经 `DockerInspectSupport.requireService` 校验；LogQL 选择器 `{<serviceLabel>="<service>"}`（+ 可选 `extraSelector`）；
  - 关键字过滤：每个关键字按字面转义正则元字符，合并为不区分大小写的行过滤 `|~ "(?i)(kw1|kw2)"`，语义与现有适配器一致（任一关键字命中）；Java 侧再做一次同口径过滤兜底；
  - 时间窗：`start`/`end` 为 null 时使用`end = now`、`start = end - 1h` 的默认回看；请求 Loki 时转 epoch 纳秒；`end < start` 返回失败；
  - 截断：请求 `limit = effectiveLimit + 1`（不超过 Loki 上限 5000），`direction=backward` 取最新；解析后若返回条数 > limit 则 `truncated=true`，仅保留最新 `limit` 条并反转为时间正序，与 `ssh-log` 的返回顺序一致；
  - 响应解析：`data.result[].stream` 标签 + `values[[ns, line]]`，`LogHit` 的 `service` 用请求服务，`file` 优先取标签 `filename`/`path`（无则 `loki`），`lineNumber` 为结果序号，`timestamp` 用 Loki 纳秒时间转本地时间，`message` 截断至 500 字符；响应 HTTP 非 200 或 `status != success` 返回可读错误（截断响应体 200 字符）。
  - 令牌只放请求头，不拼 URL、不写日志、不进错误消息。
- 默认配置：`ConnectorService.initialConfig` 对 `loki` 输出 `{"baseUrl":"http://127.0.0.1:13100"}`，项目模板 `datasources.loki.baseUrl` 可选覆盖；内置连接器名称「Loki 日志」，类别 Log。

### 5. 默认路由切换与回退

- 先保留模板默认 `logs.search = ssh-log`，在服务器采集器部署与端到端验证（采集器写入、Loki 查询、适配器 probe/query）通过后，已将模板与默认组织（id=1）的 `logs.search` 切到 `loki`；`ssh-log` 仍可显式路由回退。
- 已有组织的 `connector_route` 不强制覆写（遵守 Phase 1 语义），通过界面/接口切换；文档给出迁移命令。
- 切换后若 Loki 不可用，显式路由返回可读错误，不静默回退（与既有「显式路由失败不静默降级」一致）；用户可显式切回 `ssh-log`。

## Risks / Trade-offs

- 本地机器需保持 Docker Desktop 与反向隧道运行；休眠/断网期间日志只保留在服务器缓冲，恢复后续传；若控制面长期离线，Loki 会出现查询缺口（采集器缓冲容量有上限）。
- Fluent Bit 的 JSON 时间格式与 Loki 标签/时序需在本地真实联调确认；若 RFC3339 带时区解析不兼容，调整 `parsers.conf` 的时间格式或使用 `Time_Format` 明确配置。
- 本地单机 Loki 无副本，仅用于控制面开发/演示；生产级可替换为对象存储/分布式 Loki 或云日志服务，适配器契约不变。
- 反向隧道只有本机发起，服务器重启后需等待本机隧道重连；采集器缓冲覆盖该窗口。
- 服务器公网 IP 可能因实例停机变化：当前 `118.31.111.236` 已确认可达并完成采集器部署；IP 变更后需同步模板、连接器配置与隧道脚本，并重做采集器推送验证。

## Acceptance Criteria

- [x] `openspec validate --all --strict` 通过；
- [x] 本地 Loki 可用（`/ready` 200），本地 Fluent Bit 将 `cascade-fault-lab` 日志送入 Loki，Loki 查询能按 service/关键字/时间窗返回；
- [x] `loki` 适配器单元测试覆盖 probe、LogQL 构造（服务标签/额外选择器/关键字转义）、时间窗、limit 截断与排序、错误与密钥不泄露；
- [x] 连接器列表包含「Loki 日志」，schema 字段与密钥标记正确；路由可从 `ssh-log` 切到 `loki` 并持久化，查询返回 `source=loki`；
- [x] 服务器采集器实际部署成功且反向隧道推送验证通过；
- [x] 默认日志路由切换为 `loki` 后，告警/诊断路径日志查询回归通过；`ssh-log` 仍可显式回退；
- [x] 全量门禁（Java/Python/前端/OpenSpec）通过，README 与 VERIFICATION 更新。
