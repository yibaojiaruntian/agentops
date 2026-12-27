# Proposal: 修正故障层级判定口径（fix-sli-layering-criterion）

## Why

同一份评测协议，现在有三套分层算法，结论互相打架，阶段 B 的 12 个样本选不出来。

| 口径 | 出处 | 判据 | D0 | D2 |
| --- | --- | --- | --- | --- |
| A 告警面 | `vm-lab-20261226/_debug_scripts/_scenario_split.py` | 除根因外还有几个服务报了警 | 4 | 2 |
| B 绝对阈值 | `cascade-fault-lab/agent/eval/assert_injection.py:69` | peer HTTP p95 峰值 ≥ 200ms | — | — |
| C 协议 §6.1 | `docs/10-尺子缺口清单与D1D2场景表.md:66` | peer p95 ≥ 1.5× 基线且绝对增加 ≥ 100ms，连续 ≥ 2 点 | 0 | 6 |

协议 §6.1 早就写明 SLI-1 是**相对基线**口径，A 和 B 都没按它执行。用 C 口径对 20 个样本重算
（`vm-eval-samples/_layer_criterion_compare.json`），6 个 CPU 故障样本全部判 D2，D0 归零。

我们跑"D0"时还犯了第二个错：D0 场景卡写的是 `product-service CPU 70% + L3 c1`（`docs/10:85`），
实际用的是 D2 的 `25% + c3`。25% 配额（0.25 核）低于 product 的实测需求（每单约 2.36ms CPU），
product 被节流，peer 跟着一起劣化 —— 那 4 个"D0"本来就是 D2。

不修的后果：

- 层级结论不可复算，换个人重跑就换一个分层，报告里的 D0/D2 数字站不住。
- 阶段 B 的 4 场景 × 3 样本选不出来，D0 一格是空的。
- 论文里"按用户侧 SLI 过滤"的表述与我们自己的实现对不上。

## What Changes

1. **回归协议文本，不升协议版本**。协议 §6.1 的阈值与控制组门禁一字不改 —— 这次是**实现跑偏**，
   不是判据变更。按 AGENTS.md 要求写明原因、留独立复现证据，并在 `docs/09` §0 修订记录补一条
   "v1.2 符合性修订"。
2. **新增唯一分层模块** `cascade-fault-lab/agent/eval/layering.py`：以协议 §6.1 相对基线口径为**唯一**层级判据；
   告警面降级为记录属性 `alert_surface`，不再参与判定。
3. **断言与分层同源**：`assert_injection.py` 的 peer SLI 判定改为调用 `layering.py`，消除第二套算法。
4. **D0 按自己的场景卡重新构造**（根因专属告警 + peer 相对基线无 SLI-1 命中），
   不用 D2 的强度与并发冒充；构造不出来就如实写"未覆盖"。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `evaluation-framework`：故障层级判定口径、SLI-1 相对基线计算的输入要求、
  注入有效性断言与层级判定同源、场景卡与样本层级的绑定。
