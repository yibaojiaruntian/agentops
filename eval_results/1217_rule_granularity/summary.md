# 三路评测汇总

- 生成时间：2026-12-24T20:57:14
- 完整样本数：12；排除不完整样本：0
- 预算：预估 0.0000 元 / 上限 - / 实际 0.000000 元

| 方法 | 样本数 | 服务命中 | 类型命中(schema/network) | 类型命中(lab子类型) | 同时命中(schema) | 同时命中(lab) | 弃权率 | 误诊率 | 证据数均值 | 费用(元) | 平均耗时(ms) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| rule | 12 | 83.3% | 83.3% | 58.3% | 83.3% | 58.3% | 25.0% | 0.0% | 1.00 | 0.000000 | 294.8 |

## 按告警服务与根因关系分类

| 方法 | 关系 | 样本数 | trials | 服务命中 | 类型命中(schema) | 类型命中(lab) | 同时命中(lab) | 弃权率 | 误诊率 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| rule | control（对照） | 1 | 1 | 100.0% | 100.0% | 100.0% | 100.0% | 100.0% | 0.0% |
| rule | unknown（缺告警服务标注） | 11 | 11 | 81.8% | 81.8% | 54.5% | 54.5% | 18.2% | 0.0% |

## 粒度说明

- schema 粒度：contract-vocabulary: net_delay/net_loss/mem/mq_block normalized to network/memory/mq
- lab 子类型粒度：raw_fault_type must equal injected subtype for net_delay/net_loss; other types use schema equivalence
- 说明：当前输出契约 fault_type 枚举只含 network，不含 net_delay/net_loss；schema 命中表示命中到 network，lab 子类型命中要求模型原始输出携带 net_delay/net_loss。
