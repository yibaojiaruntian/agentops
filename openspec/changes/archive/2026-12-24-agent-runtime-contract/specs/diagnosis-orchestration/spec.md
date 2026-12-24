# diagnosis-orchestration Specification (delta)

## ADDED Requirements

### Requirement: Agent 最大诊断轮次默认与透传
系统 SHALL 将 Agent 最大工具调用轮次作为可配置项（`agent.maxRounds`），缺省值 MUST 为 8；Java 控制台构造诊断负载时 MUST 将生效值写入 `maxRounds`，Python 诊断引擎在请求未显式指定时 MUST 使用配置值，并且系统提示词的轮次预算 MUST 与生效值一致。

#### Scenario: 缺省最大轮次为 8
- **WHEN** 配置中未设置 `agent.maxRounds`
- **THEN** 诊断负载的 `maxRounds` 为 8，系统提示词按 8 轮渲染预算

#### Scenario: 配置覆盖最大轮次
- **WHEN** 配置 `agent.maxRounds` 为 6
- **THEN** 诊断负载与引擎使用的最大轮次均为 6
