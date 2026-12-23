# Design: 实时链路取证迁入新控制台并修正告警时区

## 背景

- 旧原型 `ops-console/` 的 `AlertWebhookService` + `RemoteCaptureService` 已把「AM webhook → 建事故 → capture_window.sh → scp 回 server-data-live」跑通过（事故 97 即该链路产物），但新控制台 `agentops/` 重写后只保留了告警入库与诊断编排，取证没有迁过来。
- 新控制台 `AlertPayloadParser.parseTime` 丢时区偏移；旧原型用 `OffsetDateTime.parse(t).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()`，新控制台必须对齐。

## 决策

### 1. 时区归一化：统一按系统时区

```java
OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
```

- `AlertPayloadParser.parseTime`（告警 `startsAt`）与 `SampleResolver.parseIsoTime`（样本 `label.json` 的 `inject_time/recover_time`）都走这一口径；无偏移的本地时间字符串仍按原样解析。
- 影响面：事故 `started_at` 落库、诊断 payload 的 `started_at`、`SampleResolver` 事件窗口比较、`LogTraceConnectorAdapter` 按事故匹配样本。全部依赖同一本地时间基准，统一后自洽。

### 2. RemoteCaptureService：与旧原型同口径

```
ssh -o BatchMode=yes -o ConnectTimeout=10 root@<host> \
  "cd <remoteRoot> && bash scripts/capture_window.sh --name <name> --start <startEpoch> --end <endEpoch> --interval <n> >/dev/null 2>&1 && echo CAPTURE_OK"
scp -r -o BatchMode=yes root@<host>:<remoteRoot>/data/<name> <localRoot>
```

- 事件窗口：`eventStart = startedAt - preMarginSeconds`（默认 30）、`eventEnd = min(now + postMarginSeconds, now + maxLiveTailSeconds)`（默认 30 / 60）。`capture_window.sh` 在 `end > now` 时会实时补采到 `end`，所以实时链路会先取回溯段再实时采 30 秒。
- 目录名 `incident_<eventStart yyyyMMdd_HHmmss>`，与 `SampleResolver` 的目录名时间戳口径一致；事件起点与事故 `startedAt` 相差 30 秒，在 2 分钟容差内，诊断时 `log-trace` 能命中刚取的样本。
- 单线程 + 守护线程池异步执行；`capture.enabled` 默认 false，关闭时直接返回 `capture disabled`。
- 进程执行抽象成 `CaptureCommandRunner` 接口（`run(List<String> command, int timeoutSeconds)` → `exitCode + output`），默认实现起本机 OpenSSH 进程（Windows 优先 `C:/Windows/System32/OpenSSH/ssh.exe` / `scp.exe`），测试注入假实现，不真连服务器。
- 失败（ssh 非 0、无 `CAPTURE_OK`、scp 未落目录、超时）只返回错误并记日志，不抛出到告警入库路径。

### 3. 触发点：只在新建事故时取证

`AlertService.ingest` 中 `!merged && firing` 分支在通知之后调用 `remoteCapture.captureEventAsync(...)`：

- 同指纹重复告警、同服务合并告警：不重复取证（旧原型同口径）。
- resolved 告警：不取证。
- `AlertService` 构造注入 `RemoteCaptureService`；`RemoteCaptureService` 不依赖 `AlertService`，无循环依赖。

### 4. 配置

```json
"capture": {
  "enabled": false,
  "sshTarget": "",
  "remoteRoot": "/opt/cascade-fault-lab",
  "intervalSeconds": 5,
  "preMarginSeconds": 30,
  "postMarginSeconds": 30,
  "maxLiveTailSeconds": 60,
  "timeoutSeconds": 120
}
```

- `capture.localRoot` 可配；未配时用 `agentops.samples.root`（默认 `server-data-live`），与 `SampleResolver` 同一根目录。
- `capture.sshTarget` 未配时回退 `topology.discovery.sshTarget`，与日志/容器连接器同一目标。

### 5. 接口

无新增 HTTP 接口（取证由告警入库自动触发）。

### 6. 测试

- `AlertPayloadParserTest`：UTC `startsAt` 转成本地时间；带 `+08:00` 偏移保持本地时间。
- `SampleResolverTest`：带偏移的 `label.json` 时间按本地时间比较。
- `RemoteCaptureServiceTest`：假 runner 验证 ssh 命令参数（name/start/end/interval）、成功判定（CAPTURE_OK + scp）、失败不抛、禁用时不执行。
- `AlertIngestionServiceTest`（或新测试）：新事故触发一次 capture、合并告警不触发、resolved 不触发、capture 抛异常不影响告警入库（mock `RemoteCaptureService`）。
