# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `datasource-query`、`agent-tool-loop` 规格 delta

## 2. 实验床：容器级 CPU 指标（cascade-fault-lab，先测后改）

- [x] 2.1 新增 `CgroupCpuReader`（cgroup v2/v1、无配额/缺失返回 NaN）与 `ContainerCpuMetrics`（5 个 Gauge）及单元测试（6 场景）
- [x] 2.2 同步服务器源码、重建 6 个 Java 服务镜像并部署，验证 `/actuator/prometheus` 与 Prometheus 中可见 5 个容器 CPU 指标
- [x] 2.3 `scripts/collect.sh` 的 `METRIC_QUERIES` 加入 5 个容器 CPU 指标

## 3. 告警规则（ops-monitoring）

- [x] 3.1 `ServiceCpuHigh` 改为容器 CPU 饱和率 > 80%，新增 `ServiceCpuThrottled`（节流周期占比 > 50%）
- [x] 3.2 本地 Prometheus 加载新规则，5 条规则 health=ok

## 4. Java 控制台：服务状态证据（先测后改）

- [x] 4.1 先写测试 `DockerServiceStateContainerCpuTest`：饱和率/配额/节流/其他服务基线、缺失配额保留 usage、无周期增量不除零
- [x] 4.2 `Query.ServiceState` 加法式新增 6 个容器 CPU 字段，保留旧构造兼容
- [x] 4.3 `DockerServiceStateConnectorAdapter` 查询 5 个容器 CPU 指标并计算/标注缺失
- [x] 4.4 更新隔离测试的 Prometheus 调用断言为按组织上下文逐次校验
- [x] 4.5 修复容器 CPU 证据缺陷（先测后改）：`QueryRequest` 增加 `rateWindow`，用量峰值改取 `rate()[1m]` 峰值并移除步长点差分；配额取窗口内最小正值；回归测试覆盖 5s 抓取/2s 步长与恢复后末值

## 5. Python Agent：提示词与摘要（先测后改）

- [x] 5.1 先写/更新测试：提示词以容器 CPU 为主判据、摘要输出 6 个字段、缺失为 None
- [x] 5.2 `context.py` 更新 `SYSTEM_PROMPT` 资源判据
- [x] 5.3 `tools.py` 更新 `_summarize_service_states`
- [x] 5.4 `ruff check .` 与 `pytest -q` 通过

## 6. 端到端验证与收尾

- [x] 6.1 控制组：L3 c1 / L2 c1 60s 无注入，确认容器 CPU 饱和率不触发规则（L2 c1 0 告警；L3 c1 仅无注入条件下 gateway/order 出现 pending 延迟告警、未 firing、无事故）
- [x] 6.2 注入组：product-service 70% CPU 注入 + 压测，确认 `ServiceCpuHigh` / `ServiceCpuThrottled` firing、事故创建、`get_service_state` 返回容器 CPU 字段；一次实时诊断费用 0.039102 元 ≤ 0.08 元；恢复并验证无残留
- [x] 6.3 Java 全量（410 passed）、Python（144 passed）、前端（192 passed）、OpenSpec 门禁通过；写 `VERIFICATION.md` 后归档提交（非 git 目录改动在验证报告列出）
