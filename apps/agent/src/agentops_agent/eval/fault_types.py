# ruff: noqa
# -*- coding: utf-8 -*-
"""故障类型口径统一表（评测阶段用，不进上下文、不进提示词）。

背景
----
实验床注入脚本用的故障类型名（label.json 里的 root_cause_type）是：
    cpu / mem / disk / net_delay / net_loss / exception / slow_sql / mq_block
而诊断器的输出契约（prompt.py 写死的 schema）用的是：
    cpu / memory / disk / network / slow_sql / exception / mq / unknown

两者不是一一同名，若直接做字符串比较，规则基线和模型都会被判成"类型不命中"，
这是口径问题，不是能力问题。所以评测阶段统一到**模型的输出词汇表**：

    cpu        -> cpu
    mem        -> memory
    disk       -> disk
    net_delay  -> network      （出网延迟）
    net_loss   -> network      （出网丢包；两者在本数据里都只能表现为"网络异常"）
    exception  -> exception
    slow_sql   -> slow_sql
    mq_block   -> mq
    （无）      -> unknown

注意：这张表是**评测口径**，只在模型/规则给出结论之后、做事后对照时使用，
它既不进入上下文，也不进入提示词，也不参与任何诊断决策。
"""

from __future__ import annotations

# 实验床故障类型 -> 输出契约词汇表
LAB_TO_SCHEMA = {
    "cpu": "cpu",
    "mem": "memory",
    "memory": "memory",
    "disk": "disk",
    "net_delay": "network",
    "net_loss": "network",
    "exception": "exception",
    "slow_sql": "slow_sql",
    "mq_block": "mq",
}

# 输出契约允许的取值
SCHEMA_TYPES = ("cpu", "memory", "disk", "network", "slow_sql", "exception", "mq", "unknown")


def normalize_lab_type(fault_type: str) -> str:
    """把实验床的故障类型名翻译成输出契约词汇表。"""
    if not fault_type:
        return "unknown"
    key = str(fault_type).strip().lower()
    return LAB_TO_SCHEMA.get(key, key if key in SCHEMA_TYPES else "unknown")


def normalize_model_type(fault_type: str) -> str:
    """把模型/规则给出的故障类型规整到输出契约词汇表（大小写、空格容错）。"""
    if not fault_type:
        return "unknown"
    key = str(fault_type).strip().lower().replace("-", "_").replace(" ", "_")
    if key in SCHEMA_TYPES:
        return key
    # 模型偶尔会写 mem / net_delay / mq_block 这类同义写法
    return LAB_TO_SCHEMA.get(key, "unknown")
