# VERIFICATION

> 变更：`fix-eval-log-leak`（2026-12-26）

## 1. 问题复现（修复前）

在 VMware 6 vCPU 实验床的 D1 样本（`exp_20261226_175804_L4_mq_block_rabbitmq`）上，`experiment.log` 含运维动作行：

```
[17:59:34] 执行: docker exec rabbitmq rabbitmqctl status
Status of node rabbit@cba31537f761 ...
Enabled plugin file: /etc/rabbitmq/enabled_plugins
 * rabbitmq_prometheus
```

既有脱敏规则未命中这几行，`rabbitmq`（D1 根因服务名）直接进入观测上下文：
D1 样本上下文 `rabbitmq` 出现 13 次；修复后 3 次（链路定义与拓扑，无运维动作）。

## 2. 门禁

| 检查 | 命令 | 结果 |
|---|---|---|
| 新增回归测试（修复前） | `pytest tests/test_eval_log_leak.py -q` | 4 failed, 1 passed |
| 新增回归测试（修复后） | 同上 | 5 passed |
| 摘要保留未获取标注（修复前） | `pytest tests/test_eval_log_leak.py -q` | 1 failed |
| Python 全量 | `pytest -q` | **174 passed** |
| 静态检查 | `ruff check .` | All checks passed! |
| 规格一致性 | `openspec validate --all --strict` | 19 passed, 0 failed |
| Java 后端 | 本变更未触及 | 未运行（本变更不涉及 Java） |

## 3. 真实产物核对

- 12 个同平台样本复检：`bad=-`、`leakcheck=[]`、日志工具全部 `notObtained=true` / `sample_has_no_service_logs`。
- 阶段 A 重跑产物：`eval_results/stageA2-llm-20261226`、`stageA2-agent-20261226`；首轮产物 `stageA-*` 标记作废。
- 结论：LLM 与 Agent 两路在 4 样本 × R=3 上服务/类型/同时命中均 100%、误诊 0%、控制组 3/3 正确弃权；与首轮一致，说明首轮命中不依赖泄漏。

## 4. 未做与遗留

- 未补业务日志进五件套（需重跑采样），离线样本日志证据恒为 not_obtained。
- 未实现消融开关（`runner` 仍无 ablation 参数），阶段 A 未跑消融。
- 未做 `git commit`（按毕设约定不提交）。
