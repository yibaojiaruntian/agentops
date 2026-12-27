# Proposal: 评测输入不得含注入动作泄漏（fix-eval-log-leak）

## Why

2026-12-26 在 VMware 6 vCPU 实验床样本上做阶段 A 评测时发现：`experiment.log` 的脱敏存在漏洞，
把「实验做了什么」直接喂给了 LLM 与 Agent，导致 D1（MQ 阻塞，根因 rabbitmq）的命中不可信。

- 漏洞行：`[17:59:34] 执行: docker exec rabbitmq rabbitmqctl status` 及其后续输出块
  （Enabled plugins / Node data directory / rabbitmq_prometheus 等）未被脱敏规则命中，
  `rabbitmq` 这个根因服务名直接出现在观测上下文里。
- 现有脱敏规则只覆盖 chaos/注入/恢复/限流/NanoCpus/实验目录名等关键字，漏掉「运维动作块」这一类。
- 更根本的问题：离线五件套（metrics.csv / traces.json / docker_stats.csv / experiment.log / label.json）
  里**不含服务业务日志**。`experiment.log` 是实验流水账，不是业务日志。
  把流水账当业务日志喂给 Agent，等于把实验操作当成现场证据。

阶段 A 首轮结果（D1 命中 3/3）因此作废，必须修复后重跑。

## What Changes

- `data_loader.redact_experiment_log`：新增运维动作块级丢弃——遇到「执行:」开头的动作行时，
  连同其后所有无时间戳前缀的输出行一并丢弃，直到下一条带时间戳的行；并补充 `docker exec`、
  `rabbitmqctl` 等关键字兜底。
- `offline_gateway._query_logs`：离线样本不再把实验流水账当业务日志返回，改为如实返回
  `notObtained=true`、`reason=sample_has_no_service_logs`。
- `context.check_no_leak`：泄漏词表增加 `docker exec`、`rabbitmqctl`、`执行:`，
  让同类泄漏以后被机器自检拦住，而不是靠人工排查。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `evaluation-framework`：评测输入的脱敏口径与工具可用性语义（缺失证据必须记 not_obtained，不得用实验流水账顶替业务日志）。
