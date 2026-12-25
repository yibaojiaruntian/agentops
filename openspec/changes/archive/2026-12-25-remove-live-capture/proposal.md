# Proposal: 在线诊断不再自动落本地取证目录（remove-live-capture）

## Why

当前 `AlertService` 在新建事故后异步触发 `RemoteCaptureService`，经 SSH/scp 执行 `capture_window.sh` 并把 `metrics.csv / traces.json / docker_stats.csv / experiment.log` 拉回本地 `server-data-live/incident_*`。但：

- 在线诊断已改为按事故时间窗查询 Prometheus / Loki / SSH 真实数据源；`LogTraceConnectorAdapter` 明确不读本地样本目录，`datasource-query` 规格也禁止按本地样本目录读取证据。
- 自动取证使用单线程执行器，每个任务约 60 秒；级联故障同时生成多个事故时会积压，且目录名只按 `startedAt` 生成，后一次覆盖前一次（2026-12-25 日志中同一目录被完成 3~4 次）。
- 窗口终点使用 `now + 30s`，排队后的取证窗口会跨入后续故障注入，造成样本污染。
- 这些本地文件对在线诊断没有消费方，只有离线评测与人工留档用途；离线样本应由批量实验或显式导出生成，而不是在告警链路自动写入。

## What Changes

- 删除告警接入中的自动取证触发与 `RemoteCaptureService` / SSH 命令执行器 / `capture.*` 配置项（保留 `dockerSshTarget` 对历史 `capture.sshTarget` 的兼容回退）。
- 告警接入（新建事故 firing、合并、resolved）不再执行任何 SSH/scp，也不写本地样本目录。
- 在线诊断继续通过事故时间窗查询已配置数据源（Prometheus / Loki / SSH）。
- 离线评测仍保留五件套文件格式与 `GET /api/samples`，但由批量实验/显式导出生成，不在在线告警链路自动生成。
- 更新规格、README 与进度文档；不删除既有 `server-data-*/` 评测目录。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `alert-ingestion`：移除「新事故自动取证」要求，新增「告警接入不自动落本地取证目录」要求。

## Impact

- 代码：`apps/console`（`AlertService`、`ProjectConfig`、删除 `RemoteCaptureService` 及命令执行器与相关测试）、`config/project.template.json`、`README.md`。
- 数据：不改表结构；不再自动写本地样本目录；历史 `server-data-*` 与 `server-data-live/` 保持不动。
- 费用：0 元（不调用大模型）。
