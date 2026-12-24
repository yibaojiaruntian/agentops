# Design: 评测粒度区分与告警-根因关系分类

## Context

- `contract.validate_and_normalize` 会把 `net_delay` / `net_loss` 别名映射为 `network`，归一化后无法还原模型原始输出。
- `eval/scoring.judge` 只输出 `type_match`（schema 粒度）；`aggregate` 只按全部样本汇总；`sample_category` 只区分 control / normal / mq_middleware。
- `eval/runner` 的 per_sample 记录与 `summary.md` 未展示粒度口径与告警-根因关系。
- 离线旧样本 `label.json` 没有 `alert_service` 字段；实时场景可从 `incident.service_name` 补充到事后 label。

## Goals / Non-Goals

**Goals:**

- 在不修改既有输出契约枚举与落库字段的前提下，区分 schema 粒度命中与网络子类型粒度命中。
- 统计简单样本与级联样本的分组指标，避免把简单样本命中当成级联能力。
- 所有评测产物明确标注粒度与缺失标注时的 `unknown` 归因。

**Non-Goals:**

- 不调整故障注入脚本、采集链路与实时诊断逻辑。
- 不回溯改写历史样本的 `label.json`（缺 `alert_service` 时如实归 unknown）。
- 不改变三路 runner 的预算守卫与 label 隔离规则。

## Decisions

### 1. `raw_fault_type` 加法式保留在契约输出

`validate_and_normalize` 在处理 `fault_type` 前把字符串原始值（小写、trim 后）写入 `out["raw_fault_type"]`，未提供时为 `None`；校验失败降级为 abstain 时也保留原始值用于事后分析。该字段不进入提示词、不改变 `fault_type` 归一化结果与数据库既有字段。

### 2. 两级类型匹配口径

- `schema_type_match`：模型/规则的 `fault_type` 归一化后等于实验注入类型经 `LAB_TO_SCHEMA` 归一化后的值（如 `net_delay` → `network`）。
- `lab_type_match`：在 `schema_type_match` 为真且服务无关的前提下，若实验注入的原始类型属于网络子类型（`net_delay` / `net_loss`），要求 `raw_fault_type` 归一化后与该子类型逐字一致（`raw_fault_type=network` 只算 schema 命中、不算 lab 子类型命中）；非网络类型（cpu/mem/disk/exception/slow_sql/mq_block）以 schema 级等价，不做额外惩罚。
- 兼容字段：`type_match` 保持等于 `schema_type_match`；新增 `both_match_lab`（服务命中且 lab 类型命中）。

### 3. 告警服务与根因关系分类

`alert_relation(label)`：对照样本（不要求下结论）→ `control`；取 `label.alert_service`（缺失时兼容 `alertService`）与 `root_cause_service` 比较，相等 → `simple`，不相等 → `cascade`，缺失 → `unknown`。`judge` 的每条 trial 携带 `alert_relation`；`aggregate` 增加 `by_relation` 分组（每组输出样本数、trial 数、服务/类型/同时命中率、弃权率、误诊率）。

### 4. 产物与报告

`summary.json` 增加：

- `granularity`: { `schema`: "contract-vocabulary (network)", `labSubtype`: "raw fault_type equals injected subtype (net_delay/net_loss)", `note`: ... }
- 方法级 `aggregate` 增加 `schema_type_hits` / `lab_type_hits` / `schema_type_hit_rate` / `lab_type_hit_rate` / `both_trials` 以及 `by_relation`。

`per_sample.csv` 增加 `relation`、`lab_type_hits`、`schema_type_hits` 列；`summary.md` 主表增加「类型命中(schema)」「类型命中(lab子类型)」「同时命中(lab)」列，并追加按关系分类的小表与粒度说明。`badge`/旧字段保持兼容。
