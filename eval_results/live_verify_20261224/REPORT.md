# 小批量实时验证报告（2026-12-24 晚）

## 1. 范围与预算

- 样本：CPU / mem / net_delay 各 2 次，共 6 次独立故障注入与 6 次实时诊断（监控告警 → 自动建事故 → 实时取证 → Agent 诊断）。
- 对照：同一批取证样本（补事后 `label.json`，不进入提示词/上下文）跑规则基线与单轮 LLM。
- 预算上限：0.70 元。实际模型费用：
  - 实时 Agent：**0.305971 元**（6 次，单次 0.042501 ~ 0.061892 元，均低于单次 0.08 元上限）
  - 单轮 LLM 对照：**0.059336 元**（6 次）
  - **合计：0.365307 元 / 0.70 元**
- 说明：第一次 CPU 试验（L2 并发 6）和两次 mem 试验（L2 并发 16/22）因未触发任何告警，未产生事故，不计入 6 次验证；对应注入均已恢复。

## 2. 6 个实时样本与事故

| 编号 | 故障（事后真值） | 注入参数 / 压测 | 事故 | 告警服务 → 关系 | 取证样本目录 | 实时诊断结论 |
| --- | --- | --- | --- | --- | --- | --- |
| CPU-1 | product-service / cpu | 70%，L3 100s 并发 12 | 9022 | product-service → simple | incident_20261224_211237 | possible/weak，service=product-service，type=空（raw=空） |
| CPU-2 | product-service / cpu | 70%，L2 90s 并发 16 | 9024 | product-service → simple | incident_20261224_211957 | abstain/weak，service=product-service，type=空 |
| MEM-1 | product-service / mem | 60MB(tmpfs)，L3 100s 并发 12 | 9025 | product-service → simple | incident_20261224_213247 | possible/weak，service=product-service，type=空（raw=空） |
| MEM-2 | product-service / mem | 60MB(tmpfs)，L3 100s 并发 12 | 9032 | product-service → simple | incident_20261224_213837 | abstain/weak，service=product-service，type=空 |
| NET-1 | gateway-service / net_delay | 400ms，L2 120s 并发 6 | 9033 | gateway-service → simple | incident_20261224_214427 | likely/moderate，service=gateway-service，type=network，raw=network |
| NET-2 | product-service / net_delay | 400ms，L2 120s 并发 6 | 9034 | gateway-service → cascade | incident_20261224_214857 | likely/moderate，service=product-service，type=network，raw=network |

注：
- 实时诊断结论同时保存在 Python 任务快照（含 `raw_fault_type`）与 Java 报告/步骤接口返回中。
- CPU/mem 注入一次会同时触发链路上多个服务（最多 4 条）的延迟告警并各自建事故、排队取证；上表选择的是与故障目标一致（simple）或代表级联（NET-2）的事故。
- NET-2 中告警服务是 gateway-service、根因注入目标为 product-service，属于级联样本。

## 3. 三路汇总指标（含粒度与关系分组）

统一口径见变更 `eval-granularity`：schema 粒度把 `net_delay/net_loss` 归一为 `network`；lab 子类型粒度对网络故障要求模型原始输出与注入子类型一致（如 `net_delay`）。

| 方法 | n | 服务命中 | 类型命中(schema) | 类型命中(lab子类型) | 同时命中(schema) | 弃权率 | 误诊率 | 证据数均值 | 费用(元) | 平均耗时(ms) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 规则基线 | 6 | 66.7% | 66.7% | 33.3% | 66.7% | 33.3% | 0.0% | 1.00 | 0 | 432.5 |
| 单轮 LLM | 6 | 66.7% | 50.0% | 33.3% | 50.0% | 33.3% | 16.7% | 6.50 | 0.059336 | 6344.8 |
| 实时 Agent | 6 | 100%* | 33.3% | 0.0% | 33.3% | 66.7% | 0.0% | 8.67 | 0.305971 | 27525.7 |

\* 实时 Agent 的 4 条弃权/无类型报告仍填写了候选根因服务，按当前 judge 口径服务命中计为 100%；若只统计「给出明确类型结论」的样本，仅 NET-1/NET-2 两条完整命中（服务+类型 2/6 = 33.3%）。

按告警服务与根因关系：

| 方法 | 关系 | 样本数 | 服务命中 | 类型命中(schema) | 类型命中(lab) | 同时命中(schema) | 弃权率 | 误诊率 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 规则基线 | simple | 5 | 60.0% | 60.0% | 40.0% | 60.0% | 40.0% | 0.0% |
| 规则基线 | cascade | 1 | 100% | 100% | 0.0% | 100% | 0.0% | 0.0% |
| 单轮 LLM | simple | 5 | 60.0% | 60.0% | 40.0% | 60.0% | 40.0% | 0.0% |
| 单轮 LLM | cascade | 1 | 100% | 0.0% | 0.0% | 0.0% | 0.0% | 100% |
| 实时 Agent | simple | 5 | 100%* | 20.0% | 0.0% | 20.0% | 80.0% | 0.0% |
| 实时 Agent | cascade | 1 | 100% | 100% | 0.0% | 100% | 0.0% | 0.0% |

## 4. 逐样本结论与理由

| 样本 | 规则基线 | 单轮 LLM | 实时 Agent（关键理由） |
| --- | --- | --- | --- |
| CPU-1 | likely/strong，product-service/cpu，命中 | possible/moderate，product-service/cpu，命中 | possible/weak，product-service/type 空。看到 p95/avg 超阈值与 /product/batch 延迟，但认为 CPU/内存/容器状态无异常，排除了 CPU 等类型；未对照其他服务相对 CPU 抬升 |
| CPU-2 | likely/strong，product-service/cpu，命中 | possible/weak，product-service/cpu，命中 | abstain/weak，product-service/type 空。认为超阈值集中在 /actuator/prometheus 抓取路径，业务接口 p95 未超阈值，排除了 CPU/内存/GC/变更/错误/上游传导，无法在枚举中选类型 |
| MEM-1 | 弃权 | 弃权 | possible/weak，product-service/type 空。延迟尖峰在多个服务入口，CPU/内存/容器状态/变更/错误均正常，缺少 span 分解与 DB 观测，无法定类型 |
| MEM-2 | 弃权 | 弃权 | abstain/weak，product-service/type 空。CPU/内存/GC 无压力、无错误；缺少 span 级耗时分解、SQL/连接池/网络/磁盘/线程池指标，无法确定机理 |
| NET-1 | likely/moderate，gateway-service/network，命中 schema | likely/moderate，gateway-service/network，命中 schema | likely/moderate，gateway-service/network（raw=network）。gateway span 403ms 而下游 product 0~1ms，符合网络层耗时；未给出 net_delay 子类型 |
| NET-2（级联） | likely/moderate，product-service/network，命中 schema | **误诊** likely/moderate，product-service/slow_sql | likely/moderate，product-service/network（raw=network）。gateway span 802ms 而 product 处理 1~4ms，定位 gateway→product 网络/连接环节，根因指向 product-service |

## 5. 边界说明：当前能稳定到哪一层、哪些场景仍弃权

### 能稳定到的粒度

- **schema 级 `network` 是当前最稳定的结论层**：2 个 net_delay 样本（1 simple、1 cascade）实时 Agent 均命中根因服务与 `network`，与规则基线一致；证据数 7~10 条，能引用「gateway 自耗时占比高、下游处理快」的调用链对照。
- **服务定位优于类型定位**：实时 Agent 在 4 条 CPU/mem 样本上虽弃权，仍保留正确的候选根因服务；真正的缺口在故障类型归因。
- **级联场景**：唯一 cascade 样本（告警 gateway、根因 product）实时 Agent 与规则基線均命中，单轮 LLM 误诊为 slow_sql（同一根因服务、类型错）。但 cascade 仅 1 个样本，只能作为初证，不能宣称级联能力已稳定。

### 仍未达的粒度

- **`net_delay` / `net_loss` 子类型粒度命中 0/2**：三路输出都是 `network`，没有任何一路原始输出写出 `net_delay`。这是输出契约与提示词的固有限制（`fault_type` 枚举只含 `network`，不含子类型）；本次变更只能如实把「命中 network」与「命中 net_delay」分开统计，不能伪造细粒度命中。

### 仍弃权的场景

1. **CPU 类型（0/2 类型命中）**：注入真实生效（规则基线凭相对 CPU 基线 2/2 命中 cpu），但 Agent 两次都排除 CPU：它看到 `process_cpu_usage` 但按绝对阈值/「资源无异常」判断未达异常；CPU 注入本身受 `--cpus 0.70` 配额限制，实测进程 CPU 未到告警阈值 0.85，且 `get_service_state` 反映的是查询当刻状态。单轮 LLM 两次都给出 product-service/cpu（possible），说明不是模型能力不足，而是 Agent 工具证据判据与阈值口径偏保守。
2. **MEM 类型（0/2 命中，规则/LLM 也 2/2 弃权）**：这是**观测缺口导致的弃权**，不是错误结论：
   - 本地告警规则只有 p95/avg 延迟与 CPU，没有内存阈值规则；L2 并发 16/22 下注入 60MB 容器内存不产生任何告警；
   - `get_service_state` 提供的是 JVM 内存/容器当前状态，不是容器 tmpfs/shmem 占用；Agent 查询了 `jvm_memory_used_bytes` / `jvm_gc_pause_seconds` 均正常，60MB tmpfs 注入在观测里不可见；
   - 目前 mem 样本能进入事故流，靠的是 L3 高并发本身把延迟推到阈值以上（一次注入同时告警 4 个服务），因此症状是「跨服务延迟」而非「内存压力」，Agent 弃权是诚实行为。
3. **样本量与污染边界**：6 次实时诊断中只有 2 次给出明确故障类型；CPU 样本的告警由延迟触发而非 CPU 指标规则；mem 样本的告警由 L3 负载触发；cascade 仅 1 条。**不能用本轮结果宣称「诊断能力已达标」**；`9018` 那种单次命中同样不能作为达标证据。

### 后续若要推进到下一层粒度（未在本轮实施）

- 若要在 CPU 上稳定归因：给 Agent 明确相对基线对照（同窗口各服务 CPU 倍数/分位），或调整 process_cpu_usage 异常判据，而不是只看绝对阈值 0.85。
- 若要在 mem 上可诊断：把容器内存/tmpfs 占用纳入 `get_service_state` 或 Prometheus 指标，并新增内存告警规则，否则该类故障只能靠延迟间接暴露。
- 若要把粒度推进到 `net_delay` / `net_loss`：需要扩展输出契约/提示词枚举与网络层指标（重传、丢包、连接耗时），并从证据层区分延迟与丢包。

## 6. 产物与复现

- 本报告：`D:/graduation thesis/agentops/eval_results/live_verify_20261224/REPORT.md`
- 汇总 JSON：`three_way_summary.json`、`live_agent_per_sample.json`、`offline_rule_llm/{summary.json,summary.md,per_sample.json,per_sample.csv}`
- 实时诊断证据：`cpu1|cpu2|mem1|mem2|net1|net2` 对应的 `*_submit.json` / `*_py_result.json` / `*_report.json` / `*_steps.json`
- 取证样本与事后 label：`D:/graduation thesis/server-data-live/incident_20261224_211237` 等 6 个目录
- 复现命令（评测侧）：
  ```powershell
  Set-Location 'D:/graduation thesis/agentops/apps/agent'
  $env:AGENTOPS_CONFIG='D:/graduation thesis/agentops/config/user.project.json'
  uv run python -m agentops_agent.eval.runner --samples-root 'D:/graduation thesis/server-data-live' --methods rule,llm --budget-yuan 0.25 --out-dir 'D:/graduation thesis/agentops/eval_results/live_verify_20261224/offline_rule_llm'
  ```
