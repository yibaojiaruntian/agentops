# 验证报告：故障证据可观测性与 2 核 4G 实验设计约束（fault-evidence-observability）

验证时间：2026-12-24 晚 ~ 12-25 上午。费用：实时诊断 2 次合计 **0.040040 元**（本轮总预算上限 0.16 元，单次上限 0.08 元）。

## 1. 实验床：容器内存/shmem 指标（common-lib）

- 新增 `CgroupMemoryReader`（优先 cgroup v2 `memory.current / memory.stat shmem / memory.max`，回退 v1；不可读或 `max` 返回 NaN，不填 0）与 `ContainerMemoryMetrics`（注册 Gauge `process_container_memory_used_bytes`、`process_container_memory_shmem_bytes`、`process_container_memory_limit_bytes`）。
- 部署时发现并 TDD 修复两个真实缺陷：
  1. 双构造函数缺 `@Autowired` 导致 Spring 启动报 `No default constructor found` → public 构造加 `@Autowired`，新增 `springContextInstantiatesComponentWithMeterRegistry` 回归测试。
  2. Micrometer Gauge 弱引用 target，`ContainerMemoryMetrics` 未持有 reader 导致 GC 后读数变 NaN → 持有 `private final CgroupMemoryReader reader` 强引用，新增 `keepsReaderStronglyReferencedSoGaugesDoNotGoNaN` 回归测试。
- `common-lib` 测试 **6 passed**；服务器 6 个 Java 服务镜像重建并 `--force-recreate --no-deps` 全量启动 healthy，6 个 `/actuator/prometheus` 均返回 3 个容器指标真实值（例：product used≈2.37e8、shmem 0、limit 398458880）。
- `scripts/collect.sh` `METRIC_QUERIES` 加入三个指标并部署到服务器；新样本 `metrics.csv` 含容器内存序列（CPU/memory 各 432/138 条每指标），旧样本 `incident_20261224_211237` 无该序列（离线按 null/未获取处理）。

## 2. 告警规则与控制组校准

- `ops-monitoring/rules/lab-rules.yml`：`ServiceCpuHigh` 阈值 0.85 → **0.35**；新增 `ServiceMemoryHigh`（`max by (service) (process_container_memory_shmem_bytes) > 33554432`，`for: 20s`，`rule=container_memory`、`metric=container_shmem_mb`、`scale=0.0000009536743164`、`threshold=32`）。
- 本地 Prometheus 19093 `/-/reload` 后 4 条规则 health=ok，idle warnings=0、idle alerts=0。
- 控制组：L3 c4 试探过载（9 条告警、gateway p95 0.956s）判为不可作控制组；正式控制组 **L3 并发 1、60s**（`ops-monitoring/calibration/control_L3_c1.json`）：**0 告警**、total 364 / success 364、qps 6.07、p95 全部 < 200ms、CPU 峰值最高 product 0.1261、shmem 全 0、容器 used 峰值最高 292.4MB、limit 380MiB。
- 旧 `ops-console`：`application.yml` thresholds 同步 `cpu_usage: 0.35` 并新增 `container_shmem_mb: 32`；`AlertPollingService` 增加 container_memory 检查、cpu 默认 0.35；`mvn -q test` exit 0。
- 实验设计文档 `docs/06-2核4G实验设计.md` 已写入实测控制组/注入组数据、信号映射、矩阵计数、限制。

## 3. Java 控制台：服务状态证据（先测后改）

- `Query.ServiceState` 加法式新增 6 字段：`cpuWindowPeakPercent`、`cpuPeerMedianPeakPercent`、`cpuRelativeRatio`、`containerMemoryPeakMb`、`containerShmemPeakMb`、`containerMemoryLimitMb`，保留旧 6 参构造。
- `AgentToolController.TIME_CAPABILITIES` 加入 `CAP_SERVICE_STATE`，`service.state` 注入事故时间窗（`timeRangeSource=incident`）。
- `DockerServiceStateConnectorAdapter`：窗口峰值、其他服务峰值中位数、相对倍数（不除零）、容器 used/shmem 峰值与 docker inspect limit；缺失返回 null 并写 provenance `partial/partialReason`。
- 测试更新/新增并通过；8088 已用新 jar 重启（health 200）。

## 4. Python Agent：摘要与提示词（先测后改）

- `context.py` 系统提示词新增窗口峰值/相对基线/容器内存/shmem/缺失写入 `not_obtained` 的资源判据。
- `tools.py` 服务状态摘要输出新增字段；新增 2 个测试；8000 已重启（health 200）。

## 5. 端到端真实链路实测

1. **CPU 注入**（product-service 70%，`EXP-20261225-012037`）：`ServiceCpuHigh` firing（0.394 / 0.446，阈值 0.35）并合并事故 9058；`get_service_state`（X-Incident-Id 9058）返回 `cpuWindowPeakPercent=54.29`、`cpuPeerMedianPeakPercent=15.44`、`cpuRelativeRatio=3.52`、`containerMemoryPeakMb=282.1`、`containerShmemPeakMb=0.0`、`containerMemoryLimitMb=380.0`、`timeRangeSource=incident`、`partial=false`。实时诊断 `likely/moderate`，根因 `product-service / cpu`，费用 **0.019593 元**，证据引用窗口峰值与相对基线。
2. **内存注入**（product-service 60MB tmpfs，`EXP-20261225-012746`）：自检 shmem +60MB / memory.current +61MB；`ServiceMemoryHigh` firing（原始值 6.291456e7 → 60.0MB > 32MiB）建事故 9061；`get_service_state` 返回 `containerShmemPeakMb=60.0`、`containerMemoryPeakMb=343.5`、`containerMemoryLimitMb=380.0`、`cpuWindowPeakPercent=17.3`、`cpuRelativeRatio=3.19`。实时诊断 `likely/moderate`，根因 `product-service / memory`，费用 **0.020447 元**，证据引用 shmem 60MB 与 JVM 堆平稳。
3. **干净 CPU 复测**（`EXP-20261225-013136`，product 70%，外置 L3 c4 90s + c8 60s）：事故 9064 合并 `ServiceP95LatencyHigh + ServiceCpuHigh`（firing 0.38）；`get_service_state`（9064）返回 `cpuWindowPeakPercent=50.98`、`cpuPeerMedianPeakPercent=16.57`、`cpuRelativeRatio=3.08`、`containerMemoryPeakMb=285.7`、`containerShmemPeakMb=0.0`、`containerMemoryLimitMb=380.0`。取证样本 `incident_20261225_013327`：metrics.csv product CPU 峰值 0.51、均值 0.144（其他最高 0.042），shmem 全 0；docker_stats 容器 CPU 均值 product 70.09% vs 第二名 rabbitmq 16.88%（4.15 倍）。
4. **注入有效性断言**：两样本 `assert_injection.py` **PASS**（`ops-monitoring/calibration/assert_live_samples.json`）：
   - CPU：`product-service 的进程级 CPU 增量 +0.1444 明显居首，容器级 CPU 增量 +70.1% (为第二名的 4.15 倍)`；
   - memory：`设定 60MB, 目标容器内存峰值涨 269.3MB (449%)`（docker_stats 采集晚于恢复，真实 shmem 证据在 metrics.csv）。
5. **恢复验残留**：CPU 恢复后 `NanoCpus=2000000000`、`BURN_CLEAN`、health 200；memory 恢复后 `MEM_FILE_CLEAN`、`memory.current=294420480`、`NanoCpus=2000000000`、health 200。
6. **样本准备**：`prepare_live_samples.py` 为 `incident_20261225_013327`（cpu, 70%）与 `incident_20261225_012747`（memory, 60MB）写 label.json，并在 experiment.log 末尾补录外置压测汇总（明确标注“外部压测 load_client，控制面，事后补录”；真实汇总 CPU c8 60s total 1806 success 1806 qps 30.10；memory L3 c1 90s total 627 success 627 qps 6.97）。
7. **污染样本**：CPU 首次取证 `incident_20261225_012237` 因取证单线程队列延迟跨入内存注入窗口（混入 60MB shmem，docker_stats 在恢复后），**判为污染样本、未加 label、不进入评测集**。

## 6. 测试门禁

- Java 全量（临时 `docker stop ops-loki` 后恢复）：**401 passed**，`BUILD SUCCESS`，exit 0。
- Python：`uv run ruff check .` exit 0；`uv run pytest -q` **143 passed**。
- common-lib：**6 passed**；旧 `ops-console`：`mvn -q test` exit 0。
- OpenSpec：`openspec validate --all --strict` **19 passed, 0 failed**。
- `git diff --check` exit 0。

## 7. 未覆盖 / 边界

- 样本矩阵本轮仅 cpu simple **n=1**、memory simple **n=1**，按约定标**初证**，不得宣称能力达标；cpu/memory cascade 本轮 n=0；network 沿用 2026-12-24 历史样本（simple 1、cascade 1，schema 级 `network`，子类型命中 0/2），本轮未重跑网络。
- 外置压测汇总需在取证侧汇集（本轮事后补录并标注），否则实时样本的 experiment.log 缺少压测参数。
- `docker_stats.csv` 采集可能晚于故障恢复，CPU/内存判据以 `metrics.csv` 窗口指标为准。
- 取证单线程队列延迟会造成样本时间窗跨轮污染；批量实验需等待取证完成再进入下一次注入。
- 旧样本无容器内存序列，离线按 null/未获取处理，不回溯补造。

## 8. 非 git 目录改动清单

- `cascade-fault-lab/common-lib/`：`pom.xml`、新增 `src/main/java/com/lab/common/metrics/{CgroupMemoryReader.java,ContainerMemoryMetrics.java}`、新增 `src/test/java/com/lab/common/metrics/ContainerMemoryMetricsTest.java`（已同步服务器并重建 6 服务镜像）。
- `cascade-fault-lab/scripts/collect.sh`（3 个容器内存指标，已同步服务器）、新增 `scripts/load_client.py`（外置压测客户端，已同步服务器）。
- `ops-monitoring/rules/lab-rules.yml`（CPU 0.35 + ServiceMemoryHigh 32MiB）；新增 `ops-monitoring/calibration/{run_control.py,inspect_sample.py,prepare_live_samples.py,control_L3_c1.json,control_L3_c1_trial.json,trial_L3_c4_overloaded.json,assert_live_samples.json,e2e_*load*.log}`。
- `ops-console/src/main/resources/application.yml`、`ops-console/src/main/java/com/ecut/opsconsole/service/AlertPollingService.java`（阈值同步与 container_memory 轮询）。
- `docs/06-2核4G实验设计.md`（已回填实测值）；`docs/05-毕设进度总结-供Agent同步.md`。
- `server-data-live/incident_20261225_013327/{label.json,experiment.log}`、`server-data-live/incident_20261225_012747/{label.json,experiment.log}`（外置压测汇总已标注补录）；污染样本 `incident_20261225_012237` 未加 label。
