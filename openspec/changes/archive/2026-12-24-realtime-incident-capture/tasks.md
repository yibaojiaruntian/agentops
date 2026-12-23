# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `realtime-incident-capture` 变更（proposal/design/tasks/spec delta）并通过 `openspec validate --all --strict`

## 2. 时区归一化

- [x] 2.1 `AlertPayloadParser.parseTime` 改为按系统时区转换（`atZoneSameInstant`），补 UTC 与 +08:00 两种测试
- [x] 2.2 `SampleResolver.parseIsoTime` 统一按系统时区转换，补测试

## 3. 远程取证服务

- [x] 3.1 `ProjectConfig` 新增 `capture.*` 读取方法；`config/project.template.json` 新增 `capture` 段
- [x] 3.2 新增 `CaptureCommandRunner` 接口与默认 OpenSSH 实现
- [x] 3.3 新增 `RemoteCaptureService`：事件窗口、目录名、ssh 命令、scp 回传、超时与失败处理、单线程异步
- [x] 3.4 `AlertService.ingest` 新事故 firing 时触发取证；合并/恢复不触发；异常不影响告警入库

## 4. 测试与收尾

- [x] 4.1 Java 测试：时区转换、命令参数、成功/失败/禁用、触发条件
- [x] 4.2 全量门禁（Java / 前端 / Python / OpenSpec）
- [x] 4.3 真实链路验证（不调模型、0 元）：隧道恢复后发一条 firing 告警，确认事故 `started_at` 为本地时间、样本目录落盘且可被 `SampleResolver` 命中
- [x] 4.4 更新 README 与 VERIFICATION，归档并提交
