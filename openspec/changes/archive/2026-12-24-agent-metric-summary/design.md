# Design: 指标工具摘要优先保留有效序列

## Context

`tools.py` 的 `_summarize_metrics` 当前直接 `series[:5]`，没有考虑序列是否包含非零值或幅值大小。Prometheus 对同一指标按标签返回大量序列（404 噪声、actuator、业务路由），真正异常的序列可能位于末尾，模型因此看不到关键证据。

## Goals / Non-Goals

**Goals:**

- 在摘要上限仍为 5 条的前提下，优先保留数值幅度最大的序列；全零序列最后。
- 告知模型未展示的序列数量。

**Non-Goals:**

- 不改变工具参数 schema 与查询语义。
- 不处理轮次上限、终态收敛与 `_summarize_alerts` 等其他 Agent 收敛项。

## Decisions

### 1. 按幅度排序而非只过滤零值

仅过滤零值在非零序列超过 5 条时仍可能丢掉异常幅度最大的路由；按 `max(abs(min), abs(max))` 降序可让高延迟/高负载序列优先进入上下文。排序使用稳定排序并保留原始序号作为次序键，避免同幅度序列顺序抖动。

### 2. 增加 omittedSeriesCount

模型看到 `seriesCount=15` 但只有 5 条时无法判断是工具丢了数据还是恰好只有 5 条；显式给出 `omittedSeriesCount` 降低误判。
