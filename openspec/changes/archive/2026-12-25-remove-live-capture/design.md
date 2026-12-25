# Design: 在线诊断不再自动落本地取证目录

## Context

- 在线诊断数据来源已切换为真实数据源：`query_metrics` 走 Prometheus（事故时间窗）、`get_trace` 走 Loki 日志重建、`get_logs` 走 Loki/SSH、`get_service_state` 走 Prometheus 窗口指标 + `docker inspect`；`sampleDir` 已从诊断输入移除。
- `SampleResolver` 仍被 `SampleCatalogService` 用于离线样本时间解析，离线五件套文件仍被 Python 评测与 `assert_injection.py` 使用；因此保留离线样本格式与目录读取，只移除在线自动采集。
- `RemoteCaptureService` 的队列、覆盖与窗口污染问题已在 2026-12-25 实测暴露，根因是按告警新建事故自动触发本地文件采集。

## Decisions

### 1. 删除在线自动取证链路

- `AlertService` 不再依赖 `RemoteCaptureService`，移除 `captureEventAsync` 调用与相关注释。
- 删除 `RemoteCaptureService`、`CaptureCommandRunner`、`OpenSshCaptureCommandRunner` 及对应测试。
- `ProjectConfig` 删除 `captureEnabled` / `captureSshTarget` / `captureRemoteRoot` / `captureLocalRoot` / 窗口参数等方法；`dockerSshTarget()` 保留历史 `capture.sshTarget` 回退以兼容旧配置文件，并更新注释。
- `config/project.template.json` 删除 `capture` 段；本机旧配置残留 `capture.enabled=true` 不生效（新增测试覆盖）。

### 2. 保留离线评测文件格式

- Python 评测（`sample_loader.py`、`offline_gateway.py`、`runner.py`、`rule_baseline.py`、`assert_injection.py`）与 `GET /api/samples` 继续读 `server-data-*` 五件套；历史评测集不迁移、不删除。
- `SampleResolver` 与 `SampleCatalogService` 保留，只服务离线样本目录元数据与时间解析，不参与在线诊断。
- 未来若需要把线上事故纳入评测，使用显式导出（唯一事故目录 + `label.json`），不在告警链路自动落盘。

## Risks / Trade-offs

- 实时事故不再自动保存原始四文件快照；在线诊断可回查 Prometheus/Loki/SSH 数据源（受数据源保留期约束），人工复盘需要时显式导出。
- `docker_stats.csv` 实时快照不再产生；容器内存/shmem 已由 Prometheus 指标覆盖，容器上限由 `docker inspect` 查询，诊断不依赖该文件。
