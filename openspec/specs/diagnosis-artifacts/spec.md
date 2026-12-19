# diagnosis-artifacts Specification

## Purpose
定义 AgentOps 诊断产物的存储与查询契约：诊断报告、调查步骤与证据条目的落库结构，以及按事故查询它们的返回形态，使"每条结论可回溯到证据"具备可验证的数据底座。

## Requirements

### Requirement: 诊断报告落库
系统 SHALL 存储诊断报告，报告至少包含方法（rule/llm/agent）、判定（likely/possible/unlikely/abstain）、置信度、根因服务、故障类型、证据数组、排除项数组、未获取项数组、推理说明与处置建议；报告 MUST 关联到具体事故。

#### Scenario: 报告关联事故
- **WHEN** 一份诊断报告落库
- **THEN** 报告可通过事故标识查询到，且含根因服务与判定结论

#### Scenario: 排除项与未获取项独立存储
- **WHEN** 报告含排除项与未获取信息
- **THEN** 两者分别存储，不混入证据数组

#### Scenario: 报告可追溯到模型与费用
- **WHEN** 报告由大模型生成
- **THEN** 报告记录使用模型与本次费用

### Requirement: 调查步骤落库
系统 SHALL 存储诊断过程的调查步骤，每步至少包含轮次、标题、所用工具、结论摘要与产出的证据引用；步骤 MUST 关联到事故并按轮次有序返回。

#### Scenario: 步骤按轮次有序
- **WHEN** 查询某事故的调查步骤
- **THEN** 返回的步骤按轮次递增排列，每步含标题、工具与摘要

#### Scenario: 步骤引用证据
- **WHEN** 某一步产出了证据
- **THEN** 该步骤记录引用的证据标识，可与证据账本对应

### Requirement: 证据条目落库
系统 SHALL 存储证据条目，每条证据至少包含证据类型（metric/log/command/trace/event）、来源、位置标识与观察结论，并记录该证据是支持还是排除结论。

#### Scenario: 证据三要素完整
- **WHEN** 查询证据账本
- **THEN** 每条证据含来源、位置标识与观察结论，可独立阅读

#### Scenario: 证据支持或排除语义可区分
- **WHEN** 某条证据用于排除某一故障类型
- **THEN** 该证据标记为排除，与支持性证据可区分

### Requirement: 按事故查询诊断产物
系统 SHALL 提供按事故查询报告、步骤与证据的接口；事故不存在时 MUST 返回资源不存在错误，无报告时 MUST 返回空结果而非报错。

#### Scenario: 查询已有报告的事故
- **WHEN** 按事故标识查询报告
- **THEN** 返回该事故的最新报告及其证据、排除项与未获取项

#### Scenario: 查询无报告的事故
- **WHEN** 按事故标识查询报告但该事故尚无报告
- **THEN** 返回空结果，不返回错误

#### Scenario: 查询不存在的事故
- **WHEN** 按不存在的标识查询报告
- **THEN** 返回资源不存在错误，HTTP 状态为 404

### Requirement: 调查步骤来源标注
系统 SHALL 在按事故查询调查步骤时返回每步的来源 `origin`：`agent` 表示实时诊断中 Agent 工具调用产生的步骤，`reconstructed` 表示由历史诊断报告还原的步骤；步骤 MUST 同时返回工具名、摘要与证据引用，供前端渲染命令块与证据联动。

#### Scenario: 步骤返回来源字段
- **WHEN** 查询某事故的调查步骤
- **THEN** 每条步骤含 `origin`、`round`、`title`、`tool`、`summary`、`evidenceRefs` 与 `createdAt`

#### Scenario: 无步骤返回空列表
- **WHEN** 查询尚无调查步骤的事故
- **THEN** 返回空列表，不返回错误
