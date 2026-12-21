# Verification: loki-log-source（进行中）

日期：2026-12-22  
范围：本地 Loki、服务器只读采集器资产、`loki` 连接器适配器、schema/内置连接器与路由测试。  
费用：**0 元**（未调用大模型）。

## 1. 已完成的验证

| 检查 | 命令/操作 | 结果 |
| --- | --- | --- |
| OpenSpec 校验 | `openspec validate --all --strict` | **19 passed / 0 failed**（含 change `loki-log-source`） |
| Java 全量测试 | `apps/console`: `mvn test` | **265 passed / 0 failed**（新增 Loki 适配器测试 12 + schema 测试 1 + 路由持久化测试 1） |
| 本地 Loki | `docker compose -f infra/logging/docker-compose.yml up -d` | `ops-loki` healthy，`GET http://127.0.0.1:3100/ready` 返回 200 `ready` |
| 本地采集器联调 | Fluent Bit 3.2.2 挂载真实 `cascade-fault-lab/logs` 推送到本机 Loki | 标签 `job / service` 正常；`GET /loki/api/v1/label/service/values` 返回 5 个服务；查询 `product-service` 返回 JSON 日志，事件时间戳与日志一致 |
| 适配器实查 | 编译后的 `LokiConnectorAdapter` 直连本机 Loki | probe=true (202ms)；limit=5 返回 logs=5, match=6, truncated=true, source=loki；关键字查询 logs=3, match=4 |
| 断线缓冲续传 | 停止 Loki 9 秒后重启 | 采集器保持 Up 并按退避重试（日志：`TCP connection failed ... retry`）；Loki 恢复后查询到窗口内日志（00:54:19~00:54:34），未改业务服务 |
| 资源占用 | `docker stats --no-stream` | 本地 Fluent Bit 约 **3.7MiB** RSS；Loki 约 **60.8MiB** RSS |
| 脚本语法 | PowerShell Parser 检查 `tunnel.ps1`、`deploy-collector.ps1` | 均通过 |

## 2. 未完成/待验证

- **服务器采集器实际部署**：`ssh root@118.31.108.178` 连接超时（阿里云实例可能停机或公网 IP 变化），`deploy-collector.ps1` 尚未在服务器执行。
- **控制台接口实测**：当前 IntelliJ 中运行的 8088 控制台进程为旧代码，重启后才会注册新 `loki` 连接器；尚未通过页面执行连接/路由切换（适配器逻辑已通过本地 stub 测试与真实 Loki 直连验证）。
- **默认日志路由切换**：待服务器采集器部署并验证后，再把默认组织与模板的 `logs.search` 从 `ssh-log` 切到 `loki`；保留 `ssh-log` 显式回退。
- **全量门禁**：Python / 前端门禁未在本变更中重跑（本次未修改 Python 与前端代码），归档前统一执行。
