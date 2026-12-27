# 三路评测汇总

- 生成时间：2026-12-24T21:54:06
- 完整样本数：6；排除不完整样本：16
- 预算：预估 0.1800 元 / 上限 0.2500 元 / 实际 0.059336 元

| 方法 | 样本数 | 服务命中 | 类型命中(schema/network) | 类型命中(lab子类型) | 同时命中(schema) | 同时命中(lab) | 弃权率 | 误诊率 | 证据数均值 | 费用(元) | 平均耗时(ms) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| rule | 6 | 66.7% | 66.7% | 33.3% | 66.7% | 33.3% | 33.3% | 0.0% | 1.00 | 0.000000 | 432.5 |
| llm | 6 | 66.7% | 50.0% | 33.3% | 50.0% | 33.3% | 33.3% | 16.7% | 6.50 | 0.059336 | 6344.8 |

## 按告警服务与根因关系分类

| 方法 | 关系 | 样本数 | trials | 服务命中 | 类型命中(schema) | 类型命中(lab) | 同时命中(lab) | 弃权率 | 误诊率 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| rule | cascade（级联：告警服务≠根因） | 1 | 1 | 100.0% | 100.0% | 0.0% | 0.0% | 0.0% | 0.0% |
| rule | simple（简单：告警服务=根因） | 5 | 5 | 60.0% | 60.0% | 40.0% | 40.0% | 40.0% | 0.0% |
| llm | cascade（级联：告警服务≠根因） | 1 | 1 | 100.0% | 0.0% | 0.0% | 0.0% | 0.0% | 100.0% |
| llm | simple（简单：告警服务=根因） | 5 | 5 | 60.0% | 60.0% | 40.0% | 40.0% | 40.0% | 0.0% |

## 粒度说明

- schema 粒度：contract-vocabulary: net_delay/net_loss/mem/mq_block normalized to network/memory/mq
- lab 子类型粒度：raw_fault_type must equal injected subtype for net_delay/net_loss; other types use schema equivalence
- 说明：当前输出契约 fault_type 枚举只含 network，不含 net_delay/net_loss；schema 命中表示命中到 network，lab 子类型命中要求模型原始输出携带 net_delay/net_loss。
