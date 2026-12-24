# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `evaluation-framework` 规格 delta，`openspec validate eval-granularity --strict` 通过

## 2. Python 评测实现（先测后改）

- [x] 2.1 新增/更新测试：`contract` 保留 `raw_fault_type`；`judge` 区分 schema/lab 类型命中；`alert_relation` 分 simple/cascade/unknown/control；`aggregate` 输出两级类型命中与 `by_relation`；runner `summary.json/md` 与 CSV 标注粒度与分类
- [x] 2.2 `contract.py`：加法式保留 `raw_fault_type`
- [x] 2.3 `eval/scoring.py`：新增 `alert_relation`、两级类型匹配与聚合、`by_relation`
- [x] 2.4 `eval/runner.py`：`_to_conclusion` 保留原始类型、per_sample 与 summary.md/csv 输出粒度与关系分类
- [x] 2.5 运行 `ruff check .` 与 `pytest -q` 通过

## 3. 收尾

- [x] 3.1 复核既有离线样本（若可运行）不回归；记录结果
- [x] 3.2 更新 README 与 `VERIFICATION.md`，`openspec validate --all --strict` 通过，归档并提交（一个 change 一次提交）
