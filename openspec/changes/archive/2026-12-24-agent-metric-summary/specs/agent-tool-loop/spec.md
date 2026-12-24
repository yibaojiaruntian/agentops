# agent-tool-loop Specification (delta)

## ADDED Requirements

### Requirement: 指标摘要优先保留有效序列
诊断引擎对 `query_metrics` 工具观察做摘要化时，SHALL 先对全部返回序列生成统计摘要，再按数值幅度（`max(|min|, |max|)`）降序稳定排序并保留前 5 条；数值全为 0 或缺失的序列 MUST 排在非零序列之后。摘要 MUST 保留 `seriesCount`（全部序列数）并给出 `omittedSeriesCount`（未展示的序列数），MUST NOT 仅按返回顺序截取前 5 条而丢弃数值幅度更大的序列。

#### Scenario: 零值序列不再挤掉高延迟序列
- **WHEN** `query_metrics` 返回 15 条序列，前 5 条的 `max` 均为 0，第 9 条的 `max` 为 0.407
- **THEN** 摘要的 `series` 含该高延迟序列（`max` 为 0.407），`seriesCount` 为 15，`omittedSeriesCount` 为 10

#### Scenario: 全零指标保持原顺序并限制条数
- **WHEN** `query_metrics` 返回 8 条全零序列
- **THEN** 摘要只展示前 5 条（保持原顺序），`omittedSeriesCount` 为 3
