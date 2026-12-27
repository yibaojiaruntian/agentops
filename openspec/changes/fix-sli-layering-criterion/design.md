# Design: 修正故障层级判定口径

## 1. 问题定位：同一协议三套算法

| 算法 | 位置 | 判据 | 后果 |
| --- | --- | --- | --- |
| A 告警面 | `_debug_scripts/_scenario_split.py` | `peers = [s for s in alert_counts if s != root]` | 把"谁告警"当"谁受影响"，漏掉没告警但已劣化的服务 |
| B 绝对阈值 | `agent/eval/assert_injection.py:69` | `TH_SLI_P95_MS = 200.0`，peer 峰值 ≥200ms 才算 SLI 异常 | 与告警规则 `ServiceP95LatencyHigh` 同阈值；低基线服务劣化 3 倍也认不出 |
| C 协议 §6.1 | `docs/10:66` | p95 ≥1.5×基线且绝对增加 ≥100ms，连续 ≥2 点 | 协议正式口径，当前无人执行 |

C 口径对 6 个 CPU 故障样本的复算结果（`vm-eval-samples/_layer_criterion_compare.json`）：

```
exp_20261226_171142_L3_cpu_product-service  peer_sli1=3  gateway 4.02x/+214ms/8点  order 4.02x/+214ms/9点
exp_20261226_172514_L3_cpu_product-service  peer_sli1=3  gateway 3.11x/+136ms/9点  order 3.11x/+136ms/9点
exp_20261226_180604_L3_cpu_product-service  peer_sli1=2  gateway 3.76x/+178ms/9点  order 3.83x/+179ms/8点
exp_20261226_181234_L3_cpu_product-service  peer_sli1=3  gateway 3.02x/+134ms/7点  order 3.02x/+134ms/7点
exp_20261226_190222_L3_cpu_product-service  peer_sli1=3  gateway 2.84x/+130ms/5点  order 2.72x/+122ms/5点
exp_20261227_142251_L3_cpu_product-service  peer_sli1=2  gateway 3.67x/+122ms/5点  order 3.84x/+124ms/5点
```

payment-service 全部不命中：倍数达标（3.27x~5.39x）但绝对增量只有 +76~92ms < 100ms。
这恰好说明"倍数 + 绝对增量"两个条件缺一不可 —— 单用倍数会误判，单用绝对阈值会漏判。

## 2. 目标状态：一个事实源

`cascade-fault-lab/agent/eval/layering.py` 成为层级判定的唯一实现，
`assert_injection.py` 的 peer 判定与评测侧分层脚本都调它。

```
layering.py
├── load_series(sample_dir)          # 每服务 p95 / 5xx / 请求数时序
├── pick_baseline(entry, controls)    # 同批+同链+同并发+时间最近的先前控制组
├── sli1_hit(cur, base, window)       # 协议 §6.1 判定
└── classify(sample, manifest)        # 输出层级 + 证据
```

## 3. SLI-1 相对基线计算

阈值全部来自协议 §6.1，代码里单点定义，便于审计：

```python
SLI_CRITERION_VERSION = "sli1-relative-v1"
BASELINE_P95_RATIO = 1.5       # p95 ≥ 1.5× 基线
BASELINE_P95_ABS_MS = 100.0    # 且绝对增加 ≥ 100ms
MIN_CONSECUTIVE_POINTS = 2     # 连续 ≥ 2 个采样点
ERR_RATE_DELTA_PP = 5.0        # 5xx 率增加 ≥ 5pp
ERR_RATE_RATIO = 2.0           # 或 ≥ 2 倍
THROUGHPUT_DROP_RATIO = 0.30   # 或吞吐下降 ≥ 30%
```

- **基线来源**：同 batch、同 chain、同 concurrency，且 `inject_time` 不晚于故障样本注入时刻的最近一个控制组。
  与 `run_experiment.py` 已有的"故障前必跑同负载控制组"配对关系一致；缺基线时**如实记未覆盖**，不降级为 D0。
- **基线值**：控制组该服务 p95 序列的**中位数**（抗单点毛刺）。
- **窗口对齐**：只取 `inject_time ~ recover_time` 内的点；越窗点不参与连续点计数。
- **数据源**：`metrics.csv` 的 `http_server_requests_seconds{quantile="0.95"}`（排除 `/actuator` uri）。
- **5xx**：`status != "200"` 的请求数 / 总请求数，与基线同法比较。
- **吞吐**：窗口内每秒请求数 vs 基线全窗口平均每秒请求数。

## 4. 层级判定规则（协议 §2.2 观测定义）

| 条件 | 层级 |
| --- | --- |
| 控制组（`injected=false`） | D4-CTRL |
| MQ 场景（D1-MQ-RABBIT-STOPAPP，异步 SLI 口径） | D1 |
| CPU 故障且 peer SLI-1 命中服务数 ≥ 2 | D2 |
| CPU 故障且 peer SLI-1 命中服务数 == 0 且告警服务 ⊆ {根因} | D0 |
| 其他（peer 命中 1 个 / 无基线 / 根因自身无专属告警） | **未覆盖**，如实记录原因 |

告警面（哪些服务告警、各告了几条）保留为 `alert_surface` 属性进 `MANIFEST.json` 与报告，
但**不再参与**层级判定。

## 5. D0 重新构造

D0 的两条必要条件（缺一不可）：

1. 根因服务自身出现专属告警（CPU 场景：`ServiceCpuHigh` / `ServiceCpuThrottled`，
   即容器饱和率 ≥ 80% 且节流占比 ≥ 50%，与断言主判据一致）；
2. 非根因服务相对基线**无** SLI-1 命中。

现有卡片参数 `CPU 70% + L3 c1` **自相矛盾**：`70%` 配额 = 0.7 核，
而 c1 下 product 的 CPU 需求远低于此，饱和率不可能到 80% —— product 自己都不会告警，条件 1 就过不了。

因此 D0 必须**先校准再采集**：在控制组 0 告警的前提下找到一组 (并发, 配额) 同时满足上面两条，
实测值写 `measured_strength`。校准不出来就如实写"D0 未覆盖"，
不得用 D2 的强度与并发冒充，也不得改判据去迁就。

## 6. 与断言、评测的接线

- `assert_injection.py`：`extract_features(exp_dir, baseline_dir)` 已有 baseline 参数，
  把现有 `peer_sli = [s for s, ms in http_p95.items() if ms >= TH_SLI_P95_MS]`
  换成调用 `layering.sli1_hit`；绝对阈值 200ms **保留为记录项**（`peer_abs_threshold_hit`），
  不再作为判定依据，也**不放宽**任何既有门禁。
- 判据版本 `SLI_CRITERION_VERSION` 写进断言产物与 `MANIFEST.json` 的每条样本记录。
- `rule_baseline.py` 本次**不动**（诊断方法与层级判定不是一回事；阈值冻结）。

## 7. 独立复现与验收

- 复现脚本：`vm-lab-20261226/_debug_scripts/_layer_compare.py`（已就绪），
  对 20 个样本同时跑 A/C 两口径，产物 `_layer_criterion_compare.json`。
- 验收：① 同一份样本两次复算分层结果完全一致；② 断言产物的 `peer_sli1_count`
  与分层结果逐样本一致；③ `openspec validate --all --strict` 通过；
  ④ `pytest`（`test_assert_injection.py` / `test_rule_baseline.py` / 新增 layering 测试）全绿。

## 8. 不做的事

- 不改协议 §6.1 的任何阈值数值，不放宽控制组门禁。
- 不改 `ops-monitoring/rules/lab-rules.yml` 的告警阈值（告警规则与 SLI 判定是两层）。
- 不改规则基线的判据与阈值。
- 不改历史样本的原始数据；已归集的 6 个 CPU 样本按新口径重新标注层级并留痕。
