# 日志后端（Loki + Fluent Bit），部署在 VMware 本地实验床虚拟机

> 2026-12-26 起：Loki 与只读采集器一起跑在实验床虚拟机（`lab@192.168.133.130`）上，
> 与实验床容器同机；宿主不再需要 Docker Desktop，也不再需要 SSH 反向隧道。

## 结构

| 文件 | 作用 |
| --- | --- |
| `docker-compose.yml` / `loki-config.yml` | Loki 单机模式（文件系统存储、7 天保留），容器内 3100，虚拟机宿主 3100 对外发布 |
| `collector/fluent-bit.conf` / `parsers.conf` | 只读采集配置：tail `/opt/cascade-fault-lab/logs/*/app.log`，JSON 解析，`service` 作为 Loki 流标签 |
| `collector/docker-compose.collector.yml` | 采集器容器定义（host 网络、只读挂载日志、96MB 上限） |
| `deploy-collector.ps1` | 上传配置并在虚拟机上启动 Loki 与采集器 |

## 链路

```
虚拟机 /opt/cascade-fault-lab/logs/<service>/app.log
  → Fluent Bit（只读挂载，JSON 解析，service 标签，磁盘缓冲）
  → 虚拟机 127.0.0.1:3100（与 Loki 同机，直连）
  → Loki（宿主机可直连 http://192.168.133.130:3100）
  ← 控制台 LokiConnectorAdapter 查询 /loki/api/v1/query_range
```

## 启动步骤

1. 在虚拟机上部署（宿主执行）：

   ```powershell
   powershell -ExecutionPolicy Bypass -File 'D:/graduation thesis/agentops/infra/logging/deploy-collector.ps1'
   # 默认目标 lab@192.168.133.130，部署目录 /home/lab/ops-logging
   ```

   脚本会依次：检查 SSH → 上传配置 → 启动 Loki → 启动采集器 → 打印容器状态与 `/ready`。

2. 确认就绪：

   ```powershell
   Invoke-WebRequest -UseBasicParsing http://192.168.133.130:3100/ready
   ```

3. 配置与路由：
   - `config/user.project.json` → `datasources.loki.baseUrl = http://192.168.133.130:3100`；
   - 数据库里已有的连接器实例不会被配置覆盖，用迁移脚本统一改地址：
     `infra/db/migrate-vm-lab-endpoints.sql`（prometheus / loki / log-trace / docker-* / ssh-log）。

## 验证查询

```powershell
$q = [uri]::EscapeDataString('{service="order-service"}')
Invoke-WebRequest -UseBasicParsing "http://192.168.133.130:3100/loki/api/v1/query_range?query=$q&limit=5&direction=backward"
Invoke-WebRequest -UseBasicParsing "http://192.168.133.130:3100/loki/api/v1/label/service/values"
```

## 注意

- 采集器 `Read_from_Head false`：只收启动之后的新日志，历史日志需另行回灌。
- Loki `mem_limit 384m`、采集器 `mem_limit 96m`，实验床虚拟机只有 5GB 内存，加组件后要复查 `free -m`。
- 日志目录属主是 root，采集器只读挂载即可，不要改实验床业务容器的挂载配置。
