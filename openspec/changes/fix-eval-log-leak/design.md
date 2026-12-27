# Design: 评测输入不得含注入动作泄漏

## 问题定位

脱敏入口有两处，行为不一致：

| 入口 | 用途 | 现状 |
| --- | --- | --- |
| `eval/data_loader.redact_experiment_log` | LLM 单轮路构造观测上下文 | 有规则但漏掉运维动作块 → 仍泄漏 `rabbitmq` |
| `eval/offline_gateway._query_logs` | Agent 路日志工具 | 读同一份 experiment.log → 同样泄漏 |

## 方案

### 1. 脱敏：块级丢弃运维动作

`experiment.log` 的运维动作有固定形状：一条带时间戳的「执行: <命令>」行，
后面跟若干没有时间戳前缀的命令输出，直到下一条带时间戳的行。

因此在 `redact_experiment_log` 里维护一个 `in_op_block` 状态：

- 命中 `^\[\d{2}:\d{2}:\d{2}\]\s*执行:` → 丢弃该行，置 `in_op_block=True`
- `in_op_block` 为真且当前行**没有**时间戳前缀 → 丢弃（命令输出）
- 遇到新的带时间戳前缀的行 → 退出 `in_op_block`

同时把 `docker exec`、`rabbitmqctl` 加进 `_LOG_DROP_PATTERNS` 作为兜底，
避免时间戳格式变化时又漏。

### 2. 工具：离线日志如实记 not_obtained

离线五件套没有服务业务日志。`query_logs` 若继续返回流水账，等于给模型一个
「看起来像日志、实际是实验操作记录」的证据源。因此改为：

```json
{"tool": "query_logs", "source": "offline_sample", "mock": false,
 "notObtained": true, "reason": "sample_has_no_service_logs",
 "matchCount": 0, "logs": []}
```

这与离线 `get_service_state(host)` 缺 `host_stats.csv` 时的处理一致（记 not_obtained，不伪造）。

### 3. 机器自检

把 `docker exec`、`rabbitmqctl`、`执行:` 加进 `context.LEAK_WORDS`，
命中即拒绝发起模型调用（与既有 `label.json`、`cpu_inject` 等同级）。

## 取舍

- **为什么不继续返回脱敏后的流水账**：脱敏只能挡「明显动作」，挡不住「运维快照」
  （比如 rabbitmqctl status 的输出里含服务状态与插件列表，对 D1 仍是强指向）。
  离线样本没有业务日志时，如实说「没有」比给一份次品证据更符合诚实原则，
  也让 not_obtained 召回率成为可测指标。
- **为什么不把业务日志补进五件套**：补日志要重跑实验床采样（成本高），
  且会改变已冻结的样本集。先修评测口径、如实记录局限，作为后续采样项。

## 影响

- 阶段 A 首轮（2026-12-26 18:29~18:32）的 D1 结果作废，需重跑。
- Agent 路的「日志证据」维度在离线样本上恒为 not_obtained，报告中必须写明。
