# Proposal: 评测粒度区分（network vs net_delay）与告警-根因关系分类

## Why

现有评测只按输出契约的词表比较故障类型：`net_delay`、`net_loss` 都归一成 `network`，因此无法区分「命中到 network」与「命中到 net_delay」；同时所有样本混在一起统计，没有区分「告警服务就是根因」的简单样本与「告警服务不是根因」的级联样本。结果是单次 9018 命中 `gateway-service / network` 就容易被当成细粒度能力已达标，报告也没有标注命中粒度。

## What Changes

- **保留模型原始故障类型**：`contract.validate_and_normalize` 加法式保留归一化前的 `raw_fault_type`，不影响现有枚举校验、别名映射与落库字段。
- **两级类型命中**：`judge` 同时产出 `schema_type_match`（归一化到 `network` 等契约词表）与 `lab_type_match`（网络子类型要求原始输出与实验注入类型一致，如 `net_delay`）；保留 `type_match` 作为 schema 级别名。`score_trials` 与 `aggregate` 分别统计两级类型命中率。
- **告警服务与根因关系分类**：按 `label.alert_service` 与 `label.root_cause_service` 比较把样本分为 `simple`（告警服务=根因）、`cascade`（告警服务≠根因）、`unknown`（无告警服务标注）；对照样本归 `control`。`aggregate` 输出按关系的分组指标。
- **报告标明粒度**：`summary.json` 增加 `granularity` 说明与 `byRelation` 分组；`per_sample.json/csv` 增加关系分类与两级类型命中；`summary.md` 表头与文末明确标注「schema 粒度 / lab 子类型粒度」以及分类统计。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `evaluation-framework`：新增故障类型两级粒度评分、告警-根因关系分类与报告粒度标注要求。
