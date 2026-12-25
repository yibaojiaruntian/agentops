# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `datasource-query`、`diagnosis-orchestration`、`agent-tool-loop`、`evaluation-framework` 规格 delta，`openspec validate fault-evidence-observability --strict` 通过

## 2. 实验床与告警信号（cascade-fault-lab / ops-monitoring，先测后改）

- [x] 2.1 `common-lib` 增加容器 cgroup 内存/shmem/上限 Micrometer Gauge 注册器与单元测试（文件可读时注册；不可读不注册或 NaN，不填 0）
- [x] 2.2 重建 6 个 Java 服务镜像并部署；验证各服务 `/actuator/prometheus` 含 `process_container_memory_used_bytes`、`process_container_memory_shmem_bytes`、`process_container_memory_limit_bytes`，Prometheus 经隧道可查到序列
- [x] 2.3 `scripts/collect.sh` 的 `METRIC_QUERIES` 加入三个容器内存指标；验证事件窗口采集写入 `metrics.csv`
- [x] 2.4 `scripts/load_client.py`（Python 标准库，跨平台，同 `load.sh` 链路与汇总字段）：支持 `--base-url`、`--chain`、`--duration`、`--concurrency`；本机运行指向数据面网关（直连或 SSH 隧道）
- [x] 2.5 运行 L3（及 network 所需链路）无故障控制组：确认 0 告警，记录各服务 p95、CPU 峰值、容器内存/shmem 峰值，确定并发强度
- [x] 2.6 `ops-monitoring/rules/lab-rules.yml` 新增 `ServiceMemoryHigh`（基于容器 shmem，`rule=container_memory`、字节→MB 的 scale/threshold）；按控制组校准 `ServiceCpuHigh` 阈值（高于控制组峰值、低于注入组峰值）；若保留旧 `ops-console` 轮询阈值配置则同步
- [x] 2.7 重载本地 Prometheus 规则并验证规则加载无错误；记录新阈值与控制组/注入组实测值
- [x] 2.8 编写 `D:/graduation thesis/docs/06-2核4G实验设计.md`：压测端外置与访问方式、控制组方法、故障专属信号映射表、简单/级联样本矩阵与 n<3 初证口径、docker_stats 采集时机限制、预算与记录要求

## 3. Java 控制台：服务状态证据（先测后改）

- [x] 3.1 先写/更新测试：`service.state` 注入事故时间窗（`timeRangeSource=incident`）；窗口内 CPU 峰值、其他服务峰值中位数、相对倍数；容器内存/shmem 峰值与上限；指标缺失返回 null 并标注未获取；既有 `cpuPercent`/`memoryMb` 兼容
- [x] 3.2 `AgentToolController` 的 `TIME_CAPABILITIES` 加入 `CAP_SERVICE_STATE`
- [x] 3.3 `Query.ServiceState` 加法式新增 `cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio`、`containerMemoryPeakMb`、`containerShmemPeakMb`、`containerMemoryLimitMb`（保留旧构造兼容）
- [x] 3.4 `DockerServiceStateConnectorAdapter`：窗口内查询并计算上述字段；`containerMemoryLimitMb` 来自 docker inspect；缺失/失败为 null 并写 provenance partial 原因；不除零
- [x] 3.5 运行 `mvn -q test`（全量时如需先临时 `docker stop ops-loki`，跑完 `docker start ops-loki`）

## 4. Python Agent：摘要与提示词（先测后改）

- [x] 4.1 先写/更新测试：`context.py` 系统提示词包含窗口峰值/相对基线/容器内存/shmem/缺失写入 not_obtained 的要求；`tools.py` 服务状态摘要输出新增字段
- [x] 4.2 `context.py` 更新 `SYSTEM_PROMPT` 资源判据
- [x] 4.3 `tools.py` 更新 `_summarize_service_states` 展示新增字段
- [x] 4.4 运行 `ruff check .` 与 `pytest -q` 通过

## 5. 端到端验证（小批量，控制预算）

- [x] 5.1 1 次 CPU 注入 + 1 次 memory 注入（压测端在本机，先记录控制组）：确认 `ServiceCpuHigh` / `ServiceMemoryHigh` firing、事故创建与取证落盘；`get_service_state` 返回窗口峰值、相对倍数、shmem 峰值
- [x] 5.2 提交实时诊断前给出本轮费用上限（单次 ≤ 0.08 元），验证 Agent 在 CPU/memory 样本上给出类型或至少保留相对基线与 shmem 证据；`assert_injection.py` 判定通过；故障全部恢复并确认无残留
- [x] 5.3 确认新样本 `metrics.csv` 含容器内存序列、旧样本缺失字段按 null/未获取处理；离线规则/LLM 对照如需重跑先给出预算上限
- [x] 5.4 若网络样本仍无可辨识子类型，如实记录只到 schema 级 `network`，不宣称子类型命中

## 6. 收尾

- [x] 6.1 更新 `README.md`、`docs/05-毕设进度总结-供Agent同步.md`、实验设计文档与 `VERIFICATION.md`（含非 git 目录改动清单与验证输出）
- [x] 6.2 `openspec validate --all --strict` 通过，归档并提交（一个 change 一次提交）
