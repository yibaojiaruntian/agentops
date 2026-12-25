# alert-ingestion Specification (delta)

## REMOVED Requirements

### Requirement: 新事故自动取证
**Reason**: 在线诊断已改为按事故时间窗查询 Prometheus/Loki/SSH 真实数据源，不再读取本地样本目录；自动取证会引入单线程队列积压、同名目录覆盖与跨故障窗口污染，且对在线诊断没有消费方。
**Migration**: 移除 `AlertService` 的自动取证触发与 `RemoteCaptureService`；离线评测继续使用 `server-data-*` 五件套文件，需要保留现场时通过批量实验或显式导出生成。

## ADDED Requirements

### Requirement: 告警接入不自动落本地取证目录

系统 SHALL 在告警接入时（包括新建事故的首条 firing 告警、同指纹或同服务合并告警、resolved 告警）不触发远程取证：MUST NOT 通过 SSH/scp 执行 `capture_window.sh`，MUST NOT 向本地样本根目录写入或覆盖取证目录。在线诊断的证据 MUST 通过事故时间窗向已配置的 Prometheus/Loki/SSH 数据源查询获取；离线评测五件套文件（`metrics.csv`、`traces.json`、`docker_stats.csv`、`experiment.log`、`label.json`）保持独立，不在在线告警链路自动生成。

#### Scenario: 新事故 firing 告警不触发本地取证
- **WHEN** 收到一条新建事故的 firing 告警
- **THEN** 告警与事故正常入库，不执行任何 SSH/scp 命令，不写入本地样本目录

#### Scenario: 合并与恢复告警不触发本地取证
- **WHEN** 收到同指纹重复告警、同服务合并告警或 resolved 告警
- **THEN** 不执行远程取证命令，不写入本地样本目录

#### Scenario: 残留开启配置也不落盘
- **WHEN** 配置文件中仍保留 `capture.enabled=true`
- **THEN** 告警接入仍不执行远程取证、不写入本地样本目录
