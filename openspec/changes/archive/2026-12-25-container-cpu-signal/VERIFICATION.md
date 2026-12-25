# 验证报告：容器级 CPU 主判据（container-cpu-signal）

验证时间：2026-12-25。费用：0.039102 元（实时诊断 1 次，单次预算上限 0.08 元）。

## 1. 变更范围

- 实验床（cascade-fault-lab，非 git 仓库）：
  - common-lib 新增 `CgroupCpuReader`、`ContainerCpuMetrics`（5 个 Gauge：`process_container_cpu_usage_seconds`、`process_container_cpu_quota_cores`、`process_container_cpu_periods`、`process_container_cpu_throttled_periods`、`process_container_cpu_throttled_seconds`）与 `ContainerCpuMetricsTest`；
  - `scripts/collect.sh` 的 `METRIC_QUERIES` 加入 5 个容器 CPU 指标；
  - 6 个 Java 服务镜像已重建并 `deploy.sh up`，Prometheus 中可查到 6 个服务的容器 CPU 序列。
- 告警规则（ops-monitoring，非 git 仓库）：`rules/lab-rules.yml` 5 条规则，`ServiceCpuHigh` 改为容器 CPU 饱和率 `> 80`，新增 `ServiceCpuThrottled`（节流周期占比 `> 50`）；本地 Prometheus 19093 已加载，health=ok。
- agentops（git）：
  - `Query.QueryRequest` 新增可选 `rateWindow`（兼容旧 8/9 参构造），Prometheus 适配器把选择器包装为 `rate(选择器[窗口])`（正则校验时长）；
  - `Query.ServiceState` 新增 6 个容器 CPU 字段（兼容旧构造）；
  - `DockerServiceStateConnectorAdapter` 查询容器 CPU 指标：用量峰值取 `rate(process_container_cpu_usage_seconds[1m])` 最大值、配额取窗口内最小正配额、饱和率/其他服务基线/相对倍数/节流占比，缺失如实写 partialReason；
  - Python `context.py` 提示词与 `tools.py` 服务状态摘要切到容器 CPU 主判据（JVM 仅辅助）。

## 2. 规格

- 新增 `openspec/changes/container-cpu-signal/`：proposal / design / tasks + `datasource-query`、`agent-tool-loop` 规格 delta。
- 规格明确：用量速率 MUST 由 PromQL `rate()[1m]` 按原始抓取样本计算，禁止对步长对齐点直接差分；配额 MUST 取窗口内最小正配额；无配额/缺失/分母 ≤ 0 一律 null 并标注未获取。
- `openspec validate --all --strict`：**20 passed, 0 failed**。
- `git diff --check` 通过（exit 0，仅既有 LF/CRLF 提示）。

## 3. 真实环境验证中发现并修复的缺陷（先测后改）

1. **容器 CPU 速率虚高（饱和率 250.59%）**：本地 Prometheus 抓取间隔 5s，`query_range` 步长按 `(end-start)/100` 取整为 2s，返回按步长重复的阶梯值；旧实现 `maxRate` 对相邻返回点差分，把 5s 增量压进 2s 间隔，0.7 核注入被算成 1.7541 核 / 饱和率 250.59%（其他服务中位数也被放大到 0.8378 核）。改为请求携带 `rateWindow="1m"`、由 Prometheus 计算 `rate()[1m]` 后，实测峰值 0.6995 核、饱和率 99.93%，与告警值 99.9% 一致。回归测试：`PrometheusConnectorAdapterTest`（rate 包装与非法窗口拒绝）、`DockerServiceStateContainerCpuTest`（阶梯重复采样不得虚高；先编译失败后转绿）。
2. **恢复后配额末值冲淡饱和率**：注入窗口 14:00:37–14:08:16 内 14:06:03 已恢复为 2.0 核，旧口径取窗口末值得到配额 2.0、饱和率 34.97%。改为取窗口内最小正配额后配额 0.7、饱和率 99.93%。回归测试 `quotaTakesMinimumPositiveInWindowSoPostRecoveryValueDoesNotDiluteSaturation`。

## 4. 测试门禁

| 项 | 命令 | 结果 |
| --- | --- | --- |
| Java 全量 | `mvn test`（前 `docker stop ops-loki`，后已 `docker start ops-loki`） | **410 passed, 0 failed**，BUILD SUCCESS |
| Python | `uv run ruff check .` / `uv run pytest -q`（禁用插件自动加载） | ruff 通过；**144 passed** |
| 前端 | `npm run test` / `npm run typecheck` / `npm run build` | **20 文件 / 192 测试通过**；typecheck exit 0；build exit 0（仅有既有 chunk >500kB 警告） |
| OpenSpec | `openspec validate --all --strict` | 20 passed, 0 failed |
| 空白检查 | `git diff --check` | exit 0 |

## 5. 真实环境验证

### 5.1 控制组（无注入，60s）

- `run_control.py --chain L2 --duration 60 --concurrency 1 --tag control_l2_c1_container_cpu`：`prometheus_alerts_observed=[]`（0 告警），total 410 / success 410 / p95 214.88ms，JVM CPU 峰值 product 0.099。产物 `ops-monitoring/calibration/control_l2_c1_container_cpu.json`。
- `run_control.py --chain L3 --duration 60 --concurrency 1 --tag control_container_cpu`：total 329 / success 329 / qps 5.48；仅 gateway/order `ServiceP95LatencyHigh` **pending**（未 firing、未建事故），**无任何容器 CPU 告警**；峰值 p95 gateway 0.239s、order 0.216s，JVM CPU 最高 payment 0.153。产物 `ops-monitoring/calibration/control_container_cpu.json`。

### 5.2 注入组（EXP-20261225-140110-cpu，product-service 70%，L3 c8 60s）

- 压测：total 1248 / success 1248，avg 385.5ms，p95 570.93ms。
- Prometheus 告警：`ServiceCpuHigh|product-service|firing|99.81`（一度 99.90）、`ServiceCpuThrottled|product-service|firing|98.55`（一度 90.55）。
- 告警合并：事故 9079（product-service）详情包含 `ServiceCpuHigh` firing/resolved 与 `ServiceCpuThrottled` firing/resolved，以及延迟告警；事故组 `GRP-9077`（根因 9079）。

### 5.3 服务状态证据（事故 9079 窗口 14:00:37–14:08:16，未截断）

`POST /api/agent/tools/get_service_state`（`X-Incident-Id: 9079`，`{"service":"product-service"}`）返回：

| 字段 | 值 |
| --- | --- |
| containerCpuUsagePeakCores | 0.6995 |
| containerCpuQuotaCores | 0.7 |
| containerCpuSaturationPeakPercent | 99.93 |
| containerCpuPeerMedianPeakCores | 0.2391 |
| containerCpuRelativeRatio | 2.93 |
| containerCpuThrottledRatioPercent | 68.79 |
| JVM 辅助（cpuPercent / cpuWindowPeakPercent / cpuPeerMedianPeakPercent / cpuRelativeRatio） | 0.36 / 52.57 / 16.78 / 3.13 |

- `provenance.partial=false`、`timeRangeSource=incident`、`windowClamped=false`，`provenance.query` 显示下发的 `rate(process_container_cpu_usage_seconds[1m])`。

### 5.4 实时诊断（根因事故 9079）

- `POST /api/incidents/9079/diagnoses` → task 25，约 5 次轮询（24s）完成：report 9220，`verdict=likely`、`confidence=strong`、`rootCauseService=product-service`、`faultType=cpu`、`model=deepseek-flash`、`cost=0.039102` 元、`durationMs=23998`。
- 证据 E01 直接引用容器 CPU 字段：饱和率 99.93%、用量 0.6995 / 配额 0.7、节流 57.85%、相对基线 2.93 倍；报告结论与规则告警一致。

### 5.5 恢复与残留检查

- `chaos/recover.sh EXP-20261225-140110-cpu`：成功 1 条；日志记录恢复为 `NanoCpus=2000000000`（2.00 核）。
- 服务器复核：`docker inspect` NanoCpus=2000000000；`docker exec product-service ls /tmp` 无忙循环文件（仅 hsperfdata_root、tomcat 目录）；`docker stats` product-service 0.10%。
- 告警：本地 Prometheus 活跃告警 0、Alertmanager 活跃告警 0；事故 9079 全部告警 resolved；事故组 API `GET /api/incidents/9078/group` 返回 `groupId=GRP-9077`、根因 9079 在首位，成员 9079 product、9077 order、9078 gateway、9080 payment（后三者 parent=9079）。

## 6. 未覆盖 / 边界

- `rate()[1m]` 与告警规则同窗口，对短于 1 分钟的瞬时尖峰有平滑，可能低估瞬时峰值（换取与告警判定口径一致）。
- L3 c1 控制组在无注入时出现两条 pending 延迟告警（未 firing、无事故），属当前环境基线延迟；容器 CPU 规则未误报。
- 旧 `ops-console`（legacy，alertmanager 模式下轮询关闭）未同步容器 CPU 规则。
- 本轮只覆盖 cpu 故障；memory/network/mq 等故障类型的容器级证据沿用既有字段，未做新验证。
- `eval_results/` 为未跟踪目录，未提交。

## 7. 非 git 目录改动

- `cascade-fault-lab/common-lib/src/main/java/com/lab/common/metrics/CgroupCpuReader.java`、`ContainerCpuMetrics.java`、`src/test/java/com/lab/common/metrics/ContainerCpuMetricsTest.java`
- `cascade-fault-lab/scripts/collect.sh`
- `ops-monitoring/rules/lab-rules.yml`
- `ops-monitoring/calibration/control_container_cpu.json`、`control_l2_c1_container_cpu.json`
- 服务器 `118.31.111.236:/opt/cascade-fault-lab`：6 个 Java 服务镜像重建并部署，无新增常驻容器，compose 内存预算未变。
