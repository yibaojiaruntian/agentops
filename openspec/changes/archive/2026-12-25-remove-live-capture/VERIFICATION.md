# 验证报告：在线诊断不再自动落本地取证目录（remove-live-capture）

验证时间：2026-12-25。费用：0 元（不调用大模型）。

## 1. 变更范围

- 删除告警接入中的自动取证触发：`AlertService` 不再依赖 `RemoteCaptureService`，新建事故 firing 告警只做事故/告警入库与通知，不执行任何 SSH/scp，不写本地样本目录。
- 删除 `RemoteCaptureService`、`CaptureCommandRunner`、`OpenSshCaptureCommandRunner` 及对应测试（`RemoteCaptureServiceTest`、`AlertServiceCaptureTriggerTest`）。
- `ProjectConfig` 删除 `captureEnabled` / `captureSshTarget` / `captureRemoteRoot` / `captureLocalRoot` / capture 窗口参数方法；保留 `dockerSshTarget()` 对历史 `capture.sshTarget` 的兼容回退。
- `config/project.template.json` 删除 `capture` 段。
- 保留离线评测五件套文件格式、`server-data-*` / `server-data-live/` 既有文件、`SampleCatalogService` / `GET /api/samples` 与 `SampleResolver`（仅离线样本元数据/时间解析，不参与在线诊断）。
- 更新 `README.md`、`docs/05-毕设进度总结-供Agent同步.md`、`docs/06-2核4G实验设计.md` 注明在线不再自动落盘及原因。

## 2. 规格

- 新增 `openspec/changes/remove-live-capture/`：proposal / design / tasks + `alert-ingestion` 规格 delta。
- 规格 delta 使用 `REMOVED Requirements` 移除「新事故自动取证」，并新增「告警接入不自动落本地取证目录」要求（覆盖新建事故 firing、合并/resolved 告警、旧配置残留 `capture.enabled=true` 场景）。
- `openspec validate remove-live-capture --strict` 通过；`openspec validate --all --strict` **19 passed, 0 failed**。

## 3. 测试门禁

- TDD 红阶段：新增 `AlertServiceNoCaptureTest`（4 参构造 + 无 capture 字段断言）在实现前因 `AlertService` 构造器仍要求 `RemoteCaptureService` 编译失败；实现后转绿。
- Java 全量：`mvn test` **390 passed**，`BUILD SUCCESS`（原 401，移除取证测试 13 个 + 新增 2 个）。本轮本机 Docker daemon 不可达，`docker stop/start ops-loki` 命令失败（不影响单测结果）。
- Python：`uv run ruff check .` 通过，`uv run pytest -q` **143 passed**（本变更未改 Python）。
- `git diff --check` 通过。

## 4. 真实告警冒烟验证

1. 重建并重启控制台 8088（新 jar，PID 24148）；本机 `config/user.project.json` 仍保留旧 `capture.enabled=true`。
2. 向 `POST /api/webhook/alertmanager` 提交新建事故 firing 告警（service=`capture-removal-smoke-service`，alertname=`SmokeNoCapture`）。
3. 返回 `incidentId=9066`、`status=NEW`、`merged=false`，事故正常创建。
4. 等待 5 秒后检查：`server-data-live` 目录数发送前 **41**、发送后 **41**（无新增目录）；新控制台日志 `remote-capture|RemoteCapture|取证` 匹配 **0 条**；未发起 SSH/scp。
5. 说明：冒烟产生的事故 9066 保留在本地库作为验证记录；历史 41 个样本目录未改动。

## 5. 未覆盖 / 边界

- 实时事故不再自动保存原始四文件快照；在线诊断按事故窗口查询 Prometheus/Loki/SSH 数据源（受数据源保留期约束），人工复盘如需快照应显式导出。
- `capture_window.sh` 与离线实验脚本保留在实验床侧，供离线批量实验/人工使用，不再由控制台自动调用。
- `SampleResolver` 仍存在但只服务离线样本目录匹配与 `SampleCatalogService.parseIsoTime`，在线诊断链路无调用。
- 旧配置中 `capture` 段不再解析（仅 `dockerSshTarget` 兼容读取 `capture.sshTarget`）；不需要数据库迁移。

## 6. 非 git 目录改动

- `docs/05-毕设进度总结-供Agent同步.md`、`docs/06-2核4G实验设计.md` 追加本变更说明。
- 未修改服务器与实验床脚本；未删除既有样本目录。
