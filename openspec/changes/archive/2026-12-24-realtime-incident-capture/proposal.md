# Proposal: 实时链路取证迁入新控制台并修正告警时区（realtime-incident-capture）

## Why

新控制台（`agentops/apps/console`）的告警链路目前只把 Alertmanager 告警入库成事故，**不取证**：远程取证逻辑（SSH 跑 `capture_window.sh` + scp 回样本根）只存在于旧原型 `ops-console/`，而两者都占 8088 端口不能同时启动，实时链路因此断在「告警 → 取证样本」这一环。

同时告警时间解析丢了时区偏移：Alertmanager 的 `startsAt` 是 UTC（如 `2026-12-22T00:57:07.488Z`），`AlertPayloadParser.parseTime` 用 `OffsetDateTime.parse(s).toLocalDateTime()` 直接截掉偏移量，存库变成本地时间少 8 小时（库中事故 9009 `started_at=00:57:07`、`received_at=08:57:53` 即为证据）。`SampleResolver` 按事故时间匹配样本容差只有 2 分钟，取证样本的目录名与事件窗口都按本地时间生成，这样必然匹配不到刚取的证。

## What Changes

- **告警时间归一化**：`AlertPayloadParser.parseTime` 与 `SampleResolver.parseIsoTime` 统一按系统时区转换（`atZoneSameInstant(ZoneId.systemDefault())`），带偏移的 ISO 时间（UTC 或 +08:00）都落到本地时间。
- **远程取证服务**：新增 `RemoteCaptureService`，按事故事件窗口 `[startedAt - preMargin, now + postMargin]` 生成目录名 `incident_<事件起点 yyyyMMdd_HHmmss>`，经只读 SSH 在数据面执行 `bash scripts/capture_window.sh --name ... --start <epoch> --end <epoch> --interval <n>`，再 `scp -r` 把目录拉回控制面样本根（`agentops.samples.root`，默认 `server-data-live`）。单线程异步执行，失败只记日志、不阻断告警入库。
- **触发点**：`AlertService.ingest` 在**新建事故**的首条 firing 告警后触发取证；同指纹重复、同服务合并、resolved 告警不触发。
- **配置**：`config/project.template.json` 新增 `capture` 段（`enabled` 默认 false、`sshTarget`、`remoteRoot`、`intervalSeconds`、`preMarginSeconds`、`postMarginSeconds`、`maxLiveTailSeconds`、`timeoutSeconds`）；`sshTarget` 未单配时回退 `topology.discovery.sshTarget`。

## Capabilities

### Modified Capabilities
- `alert-ingestion`：新增「告警时间归一化」与「新事故自动取证」要求。

## Impact

- 代码：`apps/console`（`AlertPayloadParser`、`SampleResolver`、`ProjectConfig`、`AlertService`、新增 `RemoteCaptureService` 及命令执行抽象、测试）、`config/project.template.json`、`README.md`。
- 数据：不改表结构；取证样本落控制面本地样本根目录。
- 费用：0 元（不调用大模型）。
