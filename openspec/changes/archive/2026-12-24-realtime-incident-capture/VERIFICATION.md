# 验证报告：实时链路取证迁入新控制台并修正告警时区（realtime-incident-capture）

验证时间：2026-12-23 晚 ~ 12-24 凌晨。费用：0 元（不调用大模型）。

## 1. 时区归一化

- `AlertPayloadParser.parseTime`：`OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()`；`SampleResolver.parseIsoTime` 同口径。
- TDD 先复现：UTC `2026-12-22T00:57:07.488Z` 修复前落成 `00:57:07.488`（少 8 小时），修复后为 `08:57:07.488`（东八区）；带 `+08:00` 偏移的 `2026-12-18T10:00:00+08:00` 仍为 `10:00:00`。
- `SampleResolverTest` 新增带 UTC 偏移的 `label.json` 用例：本地 `13:21:30` 命中窗口 `05:21:17Z~05:22:40Z`（换算为 `13:21:17~13:22:40`）。

## 2. 远程取证服务

- `CaptureCommandRunner` 接口（`run(command, timeoutSeconds)` → `exitCode + output`）+ 默认实现 `OpenSshCaptureCommandRunner`（起本机 OpenSSH 进程，Windows 优先 `C:/Windows/System32/OpenSSH/ssh.exe`/`scp.exe`，超时强杀、临时文件接收输出）。
- `RemoteCaptureService`：
  - 事件窗口 `[startedAt - 30s, now + 30s]`（上限 `now + 60s`），目录名 `incident_<start>`；
  - ssh 命令 `cd <remoteRoot> && bash scripts/capture_window.sh --name <name> --start <epoch> --end <epoch> --interval 5 >/dev/null 2>&1 && echo CAPTURE_OK`；
  - 成功判定：退出码 0 且输出含 `CAPTURE_OK`；随后 `scp -r <target>:<remoteRoot>/data/<name> <localRoot>`，本地目录存在才算成功；
  - 单线程守护线程池异步执行；`capture.enabled=false` 直接返回 `capture disabled` 不执行任何命令；任何失败只记日志不抛出。
- `AlertService.ingest`：`!merged && firing` 分支（与通知同一条件）触发 `captureEventAsync`；回调失败只记 warn。
- 配置：`ProjectConfig` 新增 `captureEnabled/captureSshTarget/captureRemoteRoot/captureLocalRoot/captureIntervalSeconds/capturePreMarginSeconds/capturePostMarginSeconds/captureMaxLiveTailSeconds/captureTimeoutSeconds`；`project.template.json` 新增 `capture` 段；本机 `user.project.json` 开启 `enabled=true`、`sshTarget=root@118.31.111.236`。

## 3. 测试

- `RemoteCaptureServiceTest` 7 个用例：事件窗口与上限、ssh 参数与 scp 回传、ssh 失败不执行 scp、无 CAPTURE_OK 判失败、scp 失败、禁用时不执行命令、localRoot 回退样本根。全部通过（假执行器，不连服务器）。
- `AlertServiceCaptureTriggerTest` 6 个用例：新事故 firing 触发一次并传入事故 started_at、重复告警不触发、同服务合并不触发、resolved 不触发、取证抛异常不阻断入库、回调失败只记日志。全部通过。
- 全量门禁：Java **355 passed**（原 340 + 新 15）、前端 typecheck + **189 passed**、Python ruff + **103 passed**、`openspec validate --all --strict` 19 passed。

## 4. 真实链路实测（2026-12-24 00:28）

1. 重启控制台（新 jar，含 `RemoteCaptureService`；`capture.enabled=true`）。
2. 发送带 UTC `startsAt=2026-12-23T16:28:01Z` 的 firing 告警（服务 `notify-service`，无活动事故）→ 返回 `incidentId=9010`、`startedAt=2026-12-24 00:28:01`（本地时间，时区换算正确）、`merged=false`。
3. 约 60 秒后控制台日志：`取证完成: /opt/cascade-fault-lab/data/incident_20261224_002731 -> D:\graduation thesis\server-data-live\incident_20261224_002731`。
4. 本地样本目录含 `metrics.csv`（330KB，1464 条时序，时间点 00:27:31~00:28:27 覆盖回溯段与实时段）、`docker_stats.csv`（44 条）、`traces.json`、`experiment.log`；目录名 `002731` = 事故开始 `00:28:01` − 30 秒余量。
5. `POST /api/agent/tools/get_trace`（`X-Incident-Id: 9010`）返回 `source=log-trace, mock=false`，`provenance.timeRangeDefaulted=true`，即命中了刚取的样本（无压测时 `traces.json` 的 `traceCount=0` 属预期）。
6. 对照：先给已有活动事故的 `order-service` 发同格式告警 → 返回 `merged=true`、未触发取证（日志无取证记录）。
7. 同一次检查发现 SSH 隧道当前未运行（`19090` 不通），`query_metrics` 返回可读错误「无法连接 http://127.0.0.1:19090」——不影响取证（取证走 SSH 命令而非隧道），但实时诊断前需先起 `ops-monitoring/tunnel.ps1`。

## 5. 未覆盖 / 边界

- 实测时服务器没有压测流量，`traces.json` 为 0 条；完整实时诊断（告警 → 压测 → 取证 → 诊断报告）待隧道恢复后另行演练。
- 取证异步且单线程：压测时多条告警可能排队，后到的取证会等前一个结束（旧原型同样限制）。
- 服务端 `capture_window.sh` 的事件窗口模式不依赖 `LOOKBACK_S`；文档中「第 4 参数 lookback」与脚本实际参数不一致，属既有文档漂移，未在本变更处理。
