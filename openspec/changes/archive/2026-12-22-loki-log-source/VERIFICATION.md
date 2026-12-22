# Verification: loki-log-source

日期：2026-12-22  
范围：控制面本地 Docker Loki（宿主 13100 → 容器 3100）、服务器只读 Fluent Bit 采集器、SSH 反向隧道、`loki` 连接器适配器与路由切换（默认切到 `loki`，保留 `ssh-log` 显式回退）。  
费用：**0 元**（未调用大模型）。

## 1. 部署结果

- **服务器**：`118.31.111.236`（SSH 首次连接已写入 known_hosts，免密登录可用），实验床 6 个业务服务与中间件容器均 healthy，`/opt/cascade-fault-lab/logs/<service>/app.log` 持续写入。
- **本机 Loki**：`infra/logging/docker-compose.yml` 启动 `ops-loki`（`grafana/loki:3.4.2`），宿主端口 `127.0.0.1:13100` 映射容器 `3100`。原因：Windows 重启后 `3003–3102` 落入 Hyper-V 动态保留区间，原 `127.0.0.1:3100` 绑定报 `bind: An attempt was made to access a socket in a way forbidden by its access permissions`；容器内与服务器反向隧道入口仍为 `3100`。
- **服务器采集器**：`deploy-collector.ps1` 上传 `fluent-bit.conf` / `parsers.conf` / `docker-compose.collector.yml` 到 `/opt/agentops-log-collector` 并启动 `ops-log-collector`（`fluent/fluent-bit:3.2.2`，host 网络、`/logs:ro` 只读挂载、内存上限 96MB）。镜像由服务器 `docker.m.daocloud.io/fluent/fluent-bit:3.2.2` 拉取后 `docker tag` 为官方名（服务器直连 Docker Hub 超时）。
- **隧道**：`ops-monitoring/tunnel.ps1` 已更新为 `root@118.31.111.236`，同时维护 `-L 127.0.0.1:19090:127.0.0.1:9090` 与 `-R 127.0.0.1:3100:127.0.0.1:13100`；实测服务器 `127.0.0.1:3100` 监听，本机 `19090` 监听。
- **控制台**：重新打包并重启 8088，启动日志显示注册 **10 个适配器**（含 `loki`）；应用 `infra/db/migrate-connector-route.sql` 后内置连接器清单同步成功，默认组织 id=1 自动生成 `Loki 日志` 连接器（id=305，`baseUrl=http://127.0.0.1:13100`）；已有 `ssh-log` 连接器配置更新为 `root@118.31.111.236`，模板与默认组织路由均切为 `loki`。

## 2. 验证矩阵

| 检查 | 命令/操作 | 结果 |
| --- | --- | --- |
| OpenSpec 校验 | `openspec validate --all --strict` | **19 passed / 0 failed**（含 change `loki-log-source`） |
| Java 全量测试 | `apps/console`: `mvn test` | **265 passed / 0 failed**（Loki 适配器 12 + schema 1 + 路由持久化 1 等） |
| 前端门禁 | `npm run typecheck` / `npm run test` / `npm run build` | typecheck 通过；**18 文件 150 tests passed**；build 成功（仅既有 chunk 体积提示） |
| Python 门禁 | `uv run ruff check .` / `uv run pytest -q` | ruff 全部通过；**93 passed** |
| 本机 Loki | `docker compose -f infra/logging/docker-compose.yml up -d` | `ops-loki` healthy（`127.0.0.1:13100->3100/tcp`），`GET http://127.0.0.1:13100/ready` 返回 `ready` |
| 服务器采集器 | 部署脚本 + `docker ps` / `docker stats` / `docker logs` | `ops-log-collector` Up；tail 监听 6 个服务的 `app.log`；内存 **3.57MiB / 96MiB**、CPU 0.14%；无错误日志 |
| 日志入库 | Loki label API + `query_range` | 6 个服务标签全部出现：gateway / notify / order / payment / product / user-service；产品日志事件时间 `2026-12-22T08:49:08.761+08:00` 与源日志一致 |
| 连接器探活 | `POST /api/connectors/305/connect` | `status=connected`，`probeElapsedMs=42`，无 probeError |
| 查询对比 | `POST /api/connectors/logs/search`（product-service，limit=5） | `ssh-log` 与 `loki` 返回的最新 5 条时间戳完全一致（`2026-12-22T08:52:34.161` ~ `08:52:48.761`），`source` 分别为 `ssh-log` / `loki`、`mock=false`、`truncated=true` |
| 关键字查询 | 同上 + `keywords=["span completed"]` | `source=loki`，`logs=5 match=6 truncated=true`，无错误 |
| 显式回退 | 路由 `loki` → `ssh-log` → `loki` | 切到 `ssh-log` 查询返回 `source=ssh-log`；切回 `loki` 后返回 `source=loki`；路由持久化到 `connector_route` |
| Loki 不可达不回退 | 停止 `ops-loki` 后查询（路由显式 `loki`） | 返回 `source=loki mock=false count=0 error=Loki 查询失败: 无法连接 http://127.0.0.1:13100（Loki 未启动或隧道未建立）`，未调用 `ssh-log` 或 Mock |
| 断线续传 | 重启 `ops-loki` 后查询断线窗口 `08:53:10–08:53:35` | 恢复后查询到窗口内 **8 条** product-service 日志（`08:53:13.760` ~ `08:53:34.849`），最新日志 `08:53:44.976`；服务器采集器保持运行并补传 |
| 网关日志 | 服务器 `curl http://127.0.0.1:8080/api/product/1` 返回 HTTP 200 | gateway 访问日志（`status=200 durationMs=882`）写入 `app.log` 并经采集器进入 Loki（`08:56:38.002`） |
| 脚本语法 | PowerShell Parser 检查 `tunnel.ps1`、`deploy-collector.ps1` | 均通过；部署脚本修复了 Windows 下 `scp` 源路径空格与远程目标缺冒号的问题 |

## 3. 端到端关键输出摘要

- 控制台路由（`GET /api/connectors/routes`）：`logs.search` 当前 `loki`，可选适配器 `["loki","ssh-log","logfile"]`；最后切换顺序 `ssh-log → loki → ssh-log → loki` 全部成功。
- 对比查询（product-service，limit=5）：
  - `SSH_DEFAULT source=ssh-log count=5 match=162 first=08:52:34.161 last=08:52:48.761`
  - `LOKI_SIMPLE source=loki count=5 match=6 first=08:52:34.161 last=08:52:48.761`
  - `matchCount` 差异原因：采集器自部署时刻（`08:49`）开始索引，Loki 中仅保留该时刻之后的日志；`ssh-log` 读取整份 `app.log` 尾部 2000 行。最新 5 条时间戳与内容一致。
- 断线测试：`DURING_OUTAGE` 返回可读错误且 `source=loki`；`LOKI_READY=True` 后恢复查询，断线窗口内 8 条日志完整补齐。
- 默认路由迁移：`config/project.template.json` 的 `connectors.routes.logs.search` 已改为 `loki`；默认组织 id=1 的 `connector_route` 已为 `loki`；其他组织如需切换可按 README 的幂等 SQL 或连接器页操作，`ssh-log` 保留显式回退。已有库需先执行 `infra/db/migrate-connector-route.sql`。

## 4. 边界与遗留

- 服务器公网 IP 变更后，需同步更新 `config/project.template.json`（`datasources.*.sshTarget`、`topology.discovery.sshTarget`）、已有连接器配置与 `ops-monitoring/tunnel.ps1`；本次已将模板/文档/占位符中的旧 IP 更新为 `118.31.111.236`，并修复本机库中其余组织遗留的旧 IP 配置行。
- 本机宿主端口使用 `13100` 规避 Windows 重启后的 Hyper-V 保留区间；若后续该端口也被保留，需同步调整 `infra/logging/docker-compose.yml`、`datasources.loki.baseUrl`、连接器配置与隧道脚本的目标端口。
- 非默认组织不会自动改为 `loki`（遵守路由按组织初始化、不覆盖用户修改的语义）。
- 未调用真实大模型；诊断链路中的日志工具回归基于控制台连接器查询接口与显式路由切换验证，费用 0 元。
