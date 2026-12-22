# 日志后端（本地 Loki + 服务器只读采集器）

## 结构

| 文件 | 作用 |
| --- | --- |
| `docker-compose.yml` / `loki-config.yml` | 控制面本地 Docker Loki（宿主 `127.0.0.1:13100` → 容器 3100，文件系统存储，7 天保留） |
| `collector/fluent-bit.conf` / `parsers.conf` | 服务器侧 Fluent Bit 只读采集配置 |
| `collector/docker-compose.collector.yml` | 服务器侧采集器容器定义（host 网络、只读挂载日志、96MB 上限） |
| `deploy-collector.ps1` | 上传配置并在服务器启动采集器 |

## 链路

```
服务器 /opt/cascade-fault-lab/logs/<service>/app.log
  → Fluent Bit（只读挂载，JSON 解析，service 标签，磁盘缓冲）
  → 服务器 127.0.0.1:3100（SSH 反向隧道）
  → 本机 127.0.0.1:13100 Loki（容器内 3100）
  ← 控制台 LokiConnectorAdapter 查询 /loki/api/v1/query_range
```

## 启动步骤

1. 启动本地 Loki（Docker Desktop 需运行）：

   ```powershell
   docker compose -f 'D:/graduation thesis/agentops/infra/logging/docker-compose.yml' up -d
   Invoke-WebRequest -UseBasicParsing http://127.0.0.1:13100/ready
   ```

2. 建立反向隧道（与既有 Prometheus 隧道同进程，脚本在运行时目录 `ops-monitoring/tunnel.ps1`）：

   ```powershell
   powershell -ExecutionPolicy Bypass -File 'D:/graduation thesis/ops-monitoring/tunnel.ps1'
   ```

   等价命令：`ssh -N -R 127.0.0.1:3100:127.0.0.1:13100 root@<服务器IP>`（仅绑定服务器 loopback）。

3. 部署服务器采集器（服务器 SSH 可达时）：

   ```powershell
   powershell -ExecutionPolicy Bypass -File 'D:/graduation thesis/agentops/infra/logging/deploy-collector.ps1'
   ```

4. 控制台连接器页配置「Loki 日志」（默认 `baseUrl = http://127.0.0.1:13100`）并点击连接，随后把 `logs.search` 路由切换为 `loki`。

> 宿主端口用 `13100` 而非 `3100`：Windows 重启后 3003–3102 可能落入 Hyper-V 动态保留区间，Docker 绑定会报 `bind: An attempt was made to access a socket in a way forbidden by its access permissions`。容器内与服务器反向隧道入口仍保持 `3100`，Java 控制台直连宿主 `13100`。

## 验证查询

```powershell
$q = [uri]::EscapeDataString('{service="order-service"}')
Invoke-WebRequest -UseBasicParsing "http://127.0.0.1:13100/loki/api/v1/query_range?query=$q&limit=5&direction=backward"
```
