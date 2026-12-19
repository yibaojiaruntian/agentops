# diagnosis-artifacts

## ADDED Requirements

### Requirement: 调查步骤来源标注
系统 SHALL 在按事故查询调查步骤时返回每步的来源 `origin`：`agent` 表示实时诊断中 Agent 工具调用产生的步骤，`reconstructed` 表示由历史诊断报告还原的步骤；步骤 MUST 同时返回工具名、摘要与证据引用，供前端渲染命令块与证据联动。

#### Scenario: 步骤返回来源字段
- **WHEN** 查询某事故的调查步骤
- **THEN** 每条步骤含 `origin`、`round`、`title`、`tool`、`summary`、`evidenceRefs` 与 `createdAt`

#### Scenario: 无步骤返回空列表
- **WHEN** 查询尚无调查步骤的事故
- **THEN** 返回空列表，不返回错误
