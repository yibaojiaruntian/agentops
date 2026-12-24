# Verification: 评测粒度区分（network vs net_delay）与告警-根因关系分类

## 1. OpenSpec 校验

- `openspec validate eval-granularity --strict` 通过。

## 2. Python 测试与静态检查（先测后改）

- RED：新增 7 个用例失败（contract 保留 raw_fault_type、两级类型命中、关系分类、聚合 by_relation、runner 产物粒度标注）。
- GREEN：
  - `ruff check .`：All checks passed。
  - `pytest -q`：**141 passed**。
- 覆盖用例：
  - `test_contract.py`：`raw_fault_type` 在别名归一化前保留（`net_delay`→`fault_type=network`，`raw_fault_type=net_delay`）；校验失败降级仍保留；缺失为 `None`。
  - `test_eval_scoring.py`：`net_delay` 样本只输出 `network` 时 schema 命中、lab 子类型不命中；原始输出 `net_delay` 两级命中；`net_loss` 样本输出 `net_delay` 只算 schema；`mem→memory` 非网络类型两级等价；`alert_relation` 分 simple/cascade/unknown/control（兼容 alertService）；`aggregate` 输出两级命中与 `by_relation`。
  - `test_eval_runner.py`：`summary.json` 含 `granularity.note`（明确 network 与 net_delay）、`schema_type_hit_rate`、`lab_type_hit_rate`、`by_relation`；`per_sample.json` 含 `relation` 与两级计数；CSV 表头含 `relation`/`lab_type_hits`；`summary.md` 标注 schema/lab 与 simple 分类。

## 3. 旧离线样本复核（不回归）

- 对 `D:/graduation thesis/server-data-1217`（12 个完整样本）重跑免费规则路，产物在 `eval_results/1217_rule_granularity/`：
  - schema 级：服务 83.3% / 类型 83.3% / 同时 83.3%，弃权 25.0%，误诊 0.0%（与改动前 10/12 口径一致）。
  - lab 子类型级：类型 58.3% / 同时 58.3%（3 个网络样本规则路只输出 `network`，无法细到 `net_delay/net_loss`，如实计为未命中子类型）。
  - 关系分类：control 1 个、unknown 11 个（旧 `label.json` 无 `alert_service` 字段，不猜测；实时验证的事后 label 会补 `alert_service` 并进入 simple/cascade 分组）。

## 4. 影响范围

- 仅评测打分与评测产物；输出契约 `fault_type` 枚举、归一化结果、落库字段与提示词均未改变（新增 `raw_fault_type` 为加法式字段）。
- 历史离线批次因缺 `alert_service` 归入 `unknown`，属于真实标注缺口而非实现缺陷。
